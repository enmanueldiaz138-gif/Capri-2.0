/**
 * PRUEBAS DE VERIFICACIÓN DE PLAY INTEGRITY (Etapa 9.7).
 *
 * Los 12 escenarios obligatorios de la especificación, con
 * dependencias simuladas inyectadas (sin red, sin secretos reales,
 * sin variables de entorno que activen ningún bypass):
 *
 *  1. Token válido pasa.
 *  2. Token ausente se rechaza.
 *  3. Token manipulado (Google lo rechaza) se rechaza.
 *  4. Hash del cuerpo incorrecto se rechaza.
 *  5. Paquete incorrecto se rechaza.
 *  6. Aplicación no reconocida se rechaza.
 *  7. Licencia inválida se rechaza.
 *  8. Integridad de dispositivo insuficiente se rechaza.
 *  9. Token vencido o con fecha futura se rechaza.
 * 10. Credenciales de Google ausentes: fallo cerrado.
 * 11. Error de OAuth se rechaza (fallo cerrado).
 * 12. Error de Google al decodificar se rechaza (fallo cerrado).
 */

import { test } from 'node:test';
import assert from 'node:assert/strict';

import {
  verifyIntegrityToken,
  sha256Base64Url,
  PACKAGE_NAME
} from '../src/integrity.js';
import {
  fetchGoogleSimulado,
  payloadValido,
  SERVICE_ACCOUNT_JSON,
  AHORA_FIJO
} from '../test-support/integrity-helpers.mjs';

const CUERPO = '{"message":"hola","model":"grok-4.7"}';
const AHORA = () => AHORA_FIJO;

function envConCredenciales() {
  return { GOOGLE_SERVICE_ACCOUNT_JSON: SERVICE_ACCOUNT_JSON };
}

async function verificar({
  token = 'token-integridad-simulado',
  rawBody = CUERPO,
  env = envConCredenciales(),
  now = AHORA,
  fetchImpl = fetchGoogleSimulado()
} = {}) {
  return verifyIntegrityToken({ token, rawBody, env, now, fetchImpl });
}

test('Play Integrity 1: el token válido pasa la verificación completa', async () => {
  const hash = await sha256Base64Url(CUERPO);
  const resultado = await verificar({
    fetchImpl: fetchGoogleSimulado({
      payload: payloadValido({ requestDetails: { requestHash: hash } })
    })
  });
  assert.deepEqual(resultado, { ok: true });
});

test('Play Integrity 2: el token ausente se rechaza sin llamar a Google', async () => {
  const fetchImpl = fetchGoogleSimulado();
  const resultado = await verificar({ token: null, fetchImpl });
  assert.equal(resultado.ok, false);
  assert.equal(resultado.status, 401);
  assert.equal(resultado.code, 'unauthorized');
  assert.equal(fetchImpl.llamadas.length, 0, 'sin token no debe llamarse a nadie');

  const vacio = await verificar({ token: '', fetchImpl });
  assert.equal(vacio.ok, false);
  assert.equal(vacio.status, 401);
});

test('Play Integrity 3: el token manipulado (Google lo rechaza) se rechaza', async () => {
  const resultado = await verificar({
    fetchImpl: fetchGoogleSimulado({ decodeStatus: 401 })
  });
  assert.equal(resultado.ok, false);
  assert.equal(resultado.status, 401);
  assert.equal(resultado.code, 'unauthorized');
});

test('Play Integrity 4: un hash de cuerpo distinto al recibido se rechaza', async () => {
  const resultado = await verificar({
    rawBody: CUERPO,
    fetchImpl: fetchGoogleSimulado({
      payload: payloadValido({ requestDetails: { requestHash: 'otro-hash-distinto' } })
    })
  });
  assert.equal(resultado.ok, false);
  assert.equal(resultado.status, 401);
});

test('Play Integrity 5: un paquete distinto a com.capri.assistant se rechaza', async () => {
  const hash = await sha256Base64Url(CUERPO);
  const resultado = await verificar({
    fetchImpl: fetchGoogleSimulado({
      payload: payloadValido({
        requestDetails: { requestHash: hash, requestPackageName: 'com.otra.app' }
      })
    })
  });
  assert.equal(resultado.ok, false);
  assert.equal(resultado.status, 401);
});

test('Play Integrity 6: una aplicación no reconocida por Play se rechaza', async () => {
  const hash = await sha256Base64Url(CUERPO);
  const resultado = await verificar({
    fetchImpl: fetchGoogleSimulado({
      payload: payloadValido({
        requestDetails: { requestHash: hash },
        appIntegrity: { appRecognitionVerdict: 'UNRECOGNIZED_VERSION' }
      })
    })
  });
  assert.equal(resultado.ok, false);
  assert.equal(resultado.status, 401);
});

test('Play Integrity 7: una licencia inválida se rechaza', async () => {
  const hash = await sha256Base64Url(CUERPO);
  const resultado = await verificar({
    fetchImpl: fetchGoogleSimulado({
      payload: payloadValido({
        requestDetails: { requestHash: hash },
        appIntegrity: { licensingVerdict: 'UNLICENSED' }
      })
    })
  });
  assert.equal(resultado.ok, false);
  assert.equal(resultado.status, 401);
});

test('Play Integrity 8: una integridad de dispositivo insuficiente se rechaza', async () => {
  const hash = await sha256Base64Url(CUERPO);
  const resultado = await verificar({
    fetchImpl: fetchGoogleSimulado({
      payload: payloadValido({
        requestDetails: { requestHash: hash },
        deviceIntegrity: { deviceRecognitionVerdict: ['VIRTUAL_ENVIRONMENT'] }
      })
    })
  });
  assert.equal(resultado.ok, false);
  assert.equal(resultado.status, 401);
});

test('Play Integrity 9: un token vencido se rechaza', async () => {
  const hash = await sha256Base64Url(CUERPO);
  const resultado = await verificar({
    fetchImpl: fetchGoogleSimulado({
      payload: payloadValido({
        requestDetails: {
          requestHash: hash,
          timestampMillis: AHORA_FIJO - 10 * 60 * 1000
        }
      })
    })
  });
  assert.equal(resultado.ok, false);
  assert.equal(resultado.status, 401);
});

test('Play Integrity 9b: una marca temporal futura se rechaza', async () => {
  const hash = await sha256Base64Url(CUERPO);
  const resultado = await verificar({
    fetchImpl: fetchGoogleSimulado({
      payload: payloadValido({
        requestDetails: {
          requestHash: hash,
          timestampMillis: AHORA_FIJO + 10 * 60 * 1000
        }
      })
    })
  });
  assert.equal(resultado.ok, false);
  assert.equal(resultado.status, 401);
});

test('Play Integrity 9c: una marca temporal ausente o no numérica se rechaza', async () => {
  const hash = await sha256Base64Url(CUERPO);
  for (const timestampMillis of [null, 'no-numerico']) {
    const resultado = await verificar({
      fetchImpl: fetchGoogleSimulado({
        payload: payloadValido({
          requestDetails: { requestHash: hash, timestampMillis }
        })
      })
    });
    assert.equal(resultado.ok, false);
    assert.equal(resultado.status, 401);
  }
});

test('Play Integrity 10: sin credenciales de Google el fallo es cerrado', async () => {
  const fetchImpl = fetchGoogleSimulado();

  const sinSecreto = await verificar({
    env: {},
    fetchImpl
  });
  assert.equal(sinSecreto.ok, false);
  assert.equal(sinSecreto.status, 500);
  assert.equal(sinSecreto.code, 'internal_error');
  assert.equal(fetchImpl.llamadas.length, 0, 'sin credenciales no debe llamarse a nadie');

  const jsonInvalido = await verificar({
    env: { GOOGLE_SERVICE_ACCOUNT_JSON: '{no-es-json' },
    fetchImpl
  });
  assert.equal(jsonInvalido.ok, false);
  assert.equal(jsonInvalido.status, 500);

  const incompleto = await verificar({
    env: {
      GOOGLE_SERVICE_ACCOUNT_JSON: JSON.stringify({ client_email: 'x@y.z' })
    },
    fetchImpl
  });
  assert.equal(incompleto.ok, false);
  assert.equal(incompleto.status, 500);
});

test('Play Integrity 11: un error de OAuth se rechaza con fallo cerrado', async () => {
  const resultado = await verificar({
    fetchImpl: fetchGoogleSimulado({ oauthStatus: 503 })
  });
  assert.equal(resultado.ok, false);
  assert.equal(resultado.status, 500);
  assert.equal(resultado.code, 'internal_error');

  const sinToken = await verificar({
    fetchImpl: fetchGoogleSimulado({ sinAccessToken: true })
  });
  assert.equal(sinToken.ok, false);
  assert.equal(sinToken.status, 500);
});

test('Play Integrity 12: un error de Google al decodificar se rechaza', async () => {
  const httpError = await verificar({
    fetchImpl: fetchGoogleSimulado({ decodeStatus: 500 })
  });
  assert.equal(httpError.ok, false);
  assert.equal(httpError.status, 401);

  const caidaDeRed = await verificar({
    fetchImpl: fetchGoogleSimulado({ lanzarEnDecode: true })
  });
  assert.equal(caidaDeRed.ok, false);
  assert.equal(caidaDeRed.status, 502);
  assert.equal(caidaDeRed.code, 'upstream_error');
});

test('Play Integrity extra: una respuesta incompleta de Google se rechaza', async () => {
  const hash = await sha256Base64Url(CUERPO);
  const completa = payloadValido({ requestDetails: { requestHash: hash } });

  const sinSecciones = await verificar({
    fetchImpl: fetchGoogleSimulado({
      payload: { requestDetails: completa.requestDetails }
    })
  });
  assert.equal(sinSecciones.ok, false);

  const sinPayload = await verificar({
    fetchImpl: fetchGoogleSimulado({ payload: null })
  });
  assert.equal(sinPayload.ok, false);
  assert.equal(sinPayload.status, 401);
});

test('Play Integrity extra: el hash es reproducible y Base64 URL-safe sin padding', async () => {
  const h1 = await sha256Base64Url(CUERPO);
  const h2 = await sha256Base64Url(CUERPO);
  assert.equal(h1, h2);
  assert.match(h1, /^[A-Za-z0-9_-]+$/);
  assert.ok(!h1.includes('='), 'sin padding');

  // Vector conocido: SHA-256("abc").
  assert.equal(
    await sha256Base64Url('abc'),
    'ungWv48Bz-pBQUDeXa4iI7ADYaOWF3qctBD_YfIAFa0'
  );
});

test('Play Integrity extra: el paquete verificado es com.capri.assistant', () => {
  assert.equal(PACKAGE_NAME, 'com.capri.assistant');
});
