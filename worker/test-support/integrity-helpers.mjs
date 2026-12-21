/**
 * AYUDANTES DE PRUEBA PARA PLAY INTEGRITY (solo pruebas).
 *
 * Simulan las fronteras externas de Google (OAuth y
 * decodeIntegrityToken) inyectando un `fetch` falso, tal como exige
 * la especificación de la Etapa 9.7: dependencias simuladas
 * inyectadas, sin red y sin secretos reales.
 *
 * La clave RSA se genera en tiempo de ejecución: NO hay ninguna
 * clave ni credencial en el repositorio. La aserción JWT que firma
 * el Worker con la clave simulada se puede verificar con la clave
 * pública correspondiente (verificación de firma real incluida).
 */

import { generateKeyPairSync } from 'node:crypto';
import { verify as verifyJwt } from 'node:crypto';
import { sha256Base64Url } from '../src/integrity.js';
import { PACKAGE_NAME } from '../src/integrity.js';

/** Cuenta de servicio SIMULADA (clave generada al vuelo). */
const { privateKey, publicKey } = generateKeyPairSync('rsa', {
  modulusLength: 2048
});

export const SERVICE_ACCOUNT = {
  client_email: 'cuenta-simulada@prueba-invalida.iam.gserviceaccount.com',
  private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }),
  token_uri: 'https://oauth2.googleapis.com/token'
};

export const SERVICE_ACCOUNT_JSON = JSON.stringify(SERVICE_ACCOUNT);
export const SERVICE_ACCOUNT_PUBLIC_KEY = publicKey;

export const PACKAGE = PACKAGE_NAME;
export const HASH_DE_PRUEBA = 'hash-simulado-sin-significado';

/** Instante fijo para pruebas deterministas (2026-01-01T00:00:00Z). */
export const AHORA_FIJO = Date.parse('2026-01-01T00:00:00Z');

export { sha256Base64Url };

/**
 * Payload externo decodificado VÁLIDO por defecto, con sustituciones
 * parciales para cada escenario.
 */
export function payloadValido(sustituciones = {}) {
  const base = {
    requestDetails: {
      requestPackageName: PACKAGE,
      requestHash: HASH_DE_PRUEBA,
      // Formato documentado por Google para JSON: int64 como
      // cadena numérica.
      timestampMillis: String(AHORA_FIJO)
    },
    appIntegrity: {
      appRecognitionVerdict: 'PLAY_RECOGNIZED',
      licensingVerdict: 'LICENSED'
    },
    deviceIntegrity: {
      deviceRecognitionVerdict: ['MEETS_DEVICE_INTEGRITY']
    }
  };
  return {
    ...base,
    ...sustituciones,
    requestDetails: { ...base.requestDetails, ...(sustituciones.requestDetails ?? {}) },
    appIntegrity: { ...base.appIntegrity, ...(sustituciones.appIntegrity ?? {}) },
    deviceIntegrity: { ...base.deviceIntegrity, ...(sustituciones.deviceIntegrity ?? {}) }
  };
}

/**
 * Router de fetch que simula las fronteras de Google.
 *
 * Opciones:
 *   - payload:       tokenPayloadExternal a devolver (por defecto válido).
 *   - oauthStatus:   HTTP del intercambio OAuth (por defecto 200).
 *   - decodeStatus:  HTTP de decodeIntegrityToken (por defecto 200).
 *   - lanzarEnDecode: si true, decode lanza error de red.
 *   - sinAccessToken: OAuth responde 200 sin access_token.
 *   - verificarFirma: verifica la aserción JWT con la clave pública
 *                     (true por defecto: la firma real se comprueba).
 */
export function fetchGoogleSimulado(opciones = {}) {
  const {
    payload = payloadValido(),
    oauthStatus = 200,
    decodeStatus = 200,
    lanzarEnDecode = false,
    sinAccessToken = false,
    verificarFirma = true,
    tokenEsperado = null
  } = opciones;

  const llamadas = [];

  async function router(url, init) {
    const destino = String(url);
    llamadas.push({ url: destino, init });

    if (destino.startsWith(SERVICE_ACCOUNT.token_uri)) {
      if (oauthStatus !== 200) {
        return new Response('oauth boom', { status: oauthStatus });
      }
      const cuerpo = String(init?.body ?? '');
      const assertion = new URLSearchParams(cuerpo).get('assertion') ?? '';
      if (verificarFirma) {
        const partes = assertion.split('.');
        if (partes.length !== 3) {
          return new Response('assertion malformada', { status: 401 });
        }
        const entrada = partes[0] + '.' + partes[1];
        const firma = Buffer.from(partes[2], 'base64url');
        const ok = verifyJwt(
          'RSA-SHA256',
          Buffer.from(entrada, 'utf8'),
          SERVICE_ACCOUNT_PUBLIC_KEY,
          firma
        );
        if (!ok) {
          return new Response('firma inválida', { status: 401 });
        }
      }
      return new Response(
        JSON.stringify(
          sinAccessToken
            ? { token_type: 'Bearer' }
            : { access_token: 'access-token-simulado', token_type: 'Bearer', expires_in: 3600 }
        ),
        { status: 200 }
      );
    }

    if (destino.includes('playintegrity.googleapis.com')) {
      if (lanzarEnDecode) {
        throw new Error('caída de red simulada hacia Google');
      }
      if (tokenEsperado !== null) {
        let tokenRecibido = null;
        try {
          tokenRecibido = JSON.parse(String(init?.body ?? '{}')).integrityToken;
        } catch {
          tokenRecibido = null;
        }
        if (tokenRecibido !== tokenEsperado) {
          // Google rechaza tokens manipulados o ajenos.
          return new Response('token rechazado', { status: 401 });
        }
      }
      if (decodeStatus !== 200) {
        return new Response('decode boom', { status: decodeStatus });
      }
      return new Response(
        JSON.stringify({ tokenPayloadExternal: payload }),
        { status: 200 }
      );
    }

    throw new Error('URL inesperada en la simulación de Google: ' + destino);
  }

  router.llamadas = llamadas;
  return router;
}

/**
 * Combina un fetch para Grok con la simulación de Google: las
 * fronteras de Google van al simulador; el resto, al fetch dado.
 */
export function conGoogleSimulado(fetchGrok, opcionesGoogle = {}) {
  const google = fetchGoogleSimulado(opcionesGoogle);
  return async function combinado(url, init) {
    const destino = String(url);
    if (
      destino.startsWith(SERVICE_ACCOUNT.token_uri) ||
      destino.includes('playintegrity.googleapis.com')
    ) {
      return google(url, init);
    }
    return fetchGrok(url, init);
  };
}
