/**
 * CAPRI ↔ PLAY INTEGRITY — VERIFICACIÓN DE INTEGRIDAD (Etapa 9.7).
 *
 * Módulo independiente de verificación de la Play Integrity Standard
 * API de Google. Sustituye a la autenticación débil por APP_TOKEN:
 * la solicitud solo se acepta si Google verifica que proviene de la
 * app instalada oficialmente (PLAY_RECOGNIZED + LICENSED) en un
 * dispositivo íntegro (MEETS_DEVICE_INTEGRITY), y si el hash del
 * cuerpo enviado coincide exactamente con el comprometido en el
 * token (el cuerpo no fue sustituido en tránsito).
 *
 * FLUJO:
 *  1. Recibe `X-Capri-Integrity-Token` (token Standard Integrity).
 *  2. SHA-256 del cuerpo HTTP original → Base64 URL-safe sin padding.
 *  3. OAuth: aserción JWT RS256 con la cuenta de servicio del SECRETO
 *     del Worker `GOOGLE_SERVICE_ACCOUNT_JSON` → access token con
 *     alcance `playintegrity`.
 *  4. `decodeIntegrityToken` (endpoint oficial de Google).
 *  5. Verificación estricta de todos los veredictos. FAIL-CLOSED:
 *     cualquier respuesta ausente, incompleta, inválida o no
 *     verificable RECHAZA la solicitud. Nunca se acepta si Google no
 *     pudo validar el token.
 *
 * PRIVACIDAD: los veredictos de integridad se usan solo para decidir
 * esta solicitud y se descartan: no se almacenan ni se reutilizan.
 * Sin logs. Sin secretos en el código.
 */

export const PACKAGE_NAME = 'com.capri.assistant';

/** Marca temporal: tolerancia futura (deriva de reloj) y edad máxima. */
const FUTURE_TOLERANCE_MS = 60_000;
const MAX_AGE_MS = 300_000;
// Rango de fecha válido para timestampMillis: época Unix (0) hasta
// 9999-12-31T23:59:59.999Z. Fuera de ahí el valor no representa una
// fecha válida y se rechaza ANTES de calcular la antigüedad.
const MAX_TIMESTAMP_MS = 253_402_300_799_999;

const SCOPE_PLAY_INTEGRITY = 'https://www.googleapis.com/auth/playintegrity';

/**
 * Endpoint OAuth FIJO de Google. NO se lee `token_uri` del JSON de
 * credenciales: una configuración incorrecta (o maliciosa) jamás
 * debe poder desviar una aserción JWT firmada a otro servidor.
 */
const OAUTH_TOKEN_ENDPOINT = 'https://oauth2.googleapis.com/token';
const DECODE_ENDPOINT = 'https://playintegrity.googleapis.com/v1/';

const B64URL = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_';

/** Codifica bytes en Base64 URL-safe SIN padding. */
export function bytesToBase64Url(bytes) {
  let out = '';
  for (let i = 0; i < bytes.length; i += 3) {
    const b0 = bytes[i];
    const b1 = i + 1 < bytes.length ? bytes[i + 1] : undefined;
    const b2 = i + 2 < bytes.length ? bytes[i + 2] : undefined;
    out += B64URL[b0 >> 2];
    out += B64URL[((b0 & 3) << 4) | ((b1 ?? 0) >> 4)];
    if (b1 === undefined) break;
    out += B64URL[((b1 & 15) << 2) | ((b2 ?? 0) >> 6)];
    if (b2 === undefined) break;
    out += B64URL[b2 & 63];
  }
  return out;
}

/** SHA-256 de un texto UTF-8 → Base64 URL-safe sin padding. */
export async function sha256Base64Url(text) {
  const digest = await crypto.subtle.digest(
    'SHA-256',
    new TextEncoder().encode(text)
  );
  return bytesToBase64Url(new Uint8Array(digest));
}

function pemToDer(pem) {
  const b64 = pem
    .replace(/-----BEGIN [^-]+-----/g, '')
    .replace(/-----END [^-]+-----/g, '')
    .replace(/\s+/g, '');
  const bin = atob(b64);
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i += 1) {
    bytes[i] = bin.charCodeAt(i);
  }
  return bytes;
}

/** Aserción JWT firmada RS256 para el intercambio OAuth. */
async function signedAssertion(serviceAccount, nowSeconds) {
  const header = { alg: 'RS256', typ: 'JWT' };
  const claims = {
    iss: serviceAccount.client_email,
    scope: SCOPE_PLAY_INTEGRITY,
    aud: OAUTH_TOKEN_ENDPOINT,
    iat: nowSeconds - 60,
    exp: nowSeconds + 3540
  };
  const input =
    bytesToBase64Url(new TextEncoder().encode(JSON.stringify(header))) +
    '.' +
    bytesToBase64Url(new TextEncoder().encode(JSON.stringify(claims)));
  const key = await crypto.subtle.importKey(
    'pkcs8',
    pemToDer(serviceAccount.private_key),
    { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' },
    false,
    ['sign']
  );
  const signature = await crypto.subtle.sign(
    'RSASSA-PKCS1-v1_5',
    key,
    new TextEncoder().encode(input)
  );
  return input + '.' + bytesToBase64Url(new Uint8Array(signature));
}

/**
 * Verifica el token de integridad contra Google y el cuerpo recibido.
 *
 * @param {{token: string|null, rawBody: string, env: Record<string,string|undefined>,
 *          now?: () => number, fetchImpl?: typeof fetch}} params
 * @returns {Promise<{ok: true} | {ok: false, status: number, code: string}>}
 */
/**
 * Analiza `timestampMillis` del veredicto con el formato que
 * documenta Google para JSON: int64 como CADENA numérica. Por
 * conveniencia también se aceptan números enteros exactos.
 *
 * Devuelve la marca temporal en milisegundos, o `null` si el valor
 * no es válido (fail-closed). Se rechaza de plano:
 *  - cadenas vacías, con espacios, signo '+', signo '-', decimales,
 *    notación exponencial o hexadecimal, ceros a la izquierda y
 *    cualquier otro texto;
 *  - booleanos, null, objetos y arrays;
 *  - números no finitos, no enteros o fuera del rango seguro de
 *    enteros de JavaScript (precisión exacta garantizada);
 *  - fechas fuera del rango válido (ver MAX_TIMESTAMP_MS).
 */
function parsearTimestampMillis(valor) {
  let ms;
  if (typeof valor === 'number') {
    ms = valor;
  } else if (typeof valor === 'string') {
    // Cadena numérica estricta y canónica: "0" o [1-9] seguido de
    // hasta 14 dígitos más (15 en total, siempre exactos).
    if (!/^(?:0|[1-9]\d{0,14})$/.test(valor)) return null;
    ms = Number(valor);
  } else {
    return null;
  }
  if (!Number.isSafeInteger(ms)) return null;
  if (ms < 0 || ms > MAX_TIMESTAMP_MS) return null;
  return ms;
}

export async function verifyIntegrityToken({
  token,
  rawBody,
  env,
  now = Date.now,
  fetchImpl = (...args) => globalThis.fetch(...args)
}) {
  // Credenciales OAuth: SOLO desde el secreto del Worker. Ausentes o
  // inválidas → fallo cerrado de configuración (el endpoint no sirve).
  const rawCredentials = env.GOOGLE_SERVICE_ACCOUNT_JSON;
  if (typeof rawCredentials !== 'string' || rawCredentials.length === 0) {
    return { ok: false, status: 500, code: 'internal_error' };
  }
  let serviceAccount;
  try {
    serviceAccount = JSON.parse(rawCredentials);
  } catch {
    return { ok: false, status: 500, code: 'internal_error' };
  }
  if (
    serviceAccount === null ||
    typeof serviceAccount.client_email !== 'string' ||
    serviceAccount.client_email.length === 0 ||
    typeof serviceAccount.private_key !== 'string' ||
    serviceAccount.private_key.length === 0
  ) {
    return { ok: false, status: 500, code: 'internal_error' };
  }
  // RECHAZO de destinos OAuth alternativos: si las credenciales
  // declaran un `token_uri` distinto del endpoint oficial de
  // Google, la configuración se rechaza completa (fail-closed) y
  // NUNCA se envía una aserción firmada a ese destino.
  if (
    serviceAccount.token_uri !== undefined &&
    serviceAccount.token_uri !== OAUTH_TOKEN_ENDPOINT
  ) {
    return { ok: false, status: 500, code: 'internal_error' };
  }

  // Token ausente o vacío: rechazo inmediato, sin llamar a nadie.
  if (typeof token !== 'string' || token.length === 0) {
    return { ok: false, status: 401, code: 'unauthorized' };
  }

  // Hash del cuerpo HTTP ORIGINAL (el exactamente recibido).
  const requestHash = await sha256Base64Url(rawBody);

  // ── OAuth: aserción JWT RS256 → access token (alcance playintegrity)
  let accessToken;
  try {
    const assertion = await signedAssertion(
      serviceAccount,
      Math.floor(now() / 1000)
    );
    const response = await fetchImpl(OAUTH_TOKEN_ENDPOINT, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      // Sin seguir redirecciones: la aserción firmada jamás puede
      // terminar en un servidor distinto del oficial de Google.
      redirect: 'error',
      body: new URLSearchParams({
        grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer',
        assertion
      })
    });
    if (!response.ok) {
      // Error de OAuth: sin verificación no se acepta nada (fail-closed).
      return { ok: false, status: 500, code: 'internal_error' };
    }
    const payload = await response.json();
    accessToken = payload?.access_token;
    if (typeof accessToken !== 'string' || accessToken.length === 0) {
      return { ok: false, status: 500, code: 'internal_error' };
    }
  } catch {
    return { ok: false, status: 500, code: 'internal_error' };
  }

  // ── decodeIntegrityToken (endpoint oficial de Google) ─────────
  let decoded;
  try {
    const response = await fetchImpl(
      DECODE_ENDPOINT + encodeURIComponent(PACKAGE_NAME) + ':decodeIntegrityToken',
      {
        method: 'POST',
        headers: {
          'Authorization': 'Bearer ' + accessToken,
          'Content-Type': 'application/json'
        },
        redirect: 'error',
        body: JSON.stringify({ integrityToken: token })
      }
    );
    if (!response.ok) {
      // Google rechazó el token (manipulado/vencido/ajeno): 401.
      return { ok: false, status: 401, code: 'unauthorized' };
    }
    decoded = await response.json();
  } catch {
    // Sin verificación posible: nunca aceptar (fail-closed).
    return { ok: false, status: 502, code: 'upstream_error' };
  }

  // ── Verificación estricta de TODOS los veredictos ─────────────
  // Cualquier campo ausente, con tipo distinto o fuera de contrato
  // rechaza: una respuesta incompleta no es una respuesta válida.
  const payload = decoded?.tokenPayloadExternal;
  if (payload === null || typeof payload !== 'object') {
    return { ok: false, status: 401, code: 'unauthorized' };
  }

  const details = payload.requestDetails;
  const app = payload.appIntegrity;
  const device = payload.deviceIntegrity;
  if (
    details === null || typeof details !== 'object' ||
    app === null || typeof app !== 'object' ||
    device === null || typeof device !== 'object'
  ) {
    return { ok: false, status: 401, code: 'unauthorized' };
  }

  // Paquete solicitado: exactamente el de la app oficial.
  if (details.requestPackageName !== PACKAGE_NAME) {
    return { ok: false, status: 401, code: 'unauthorized' };
  }

  // Hash comprometido en el token = hash del cuerpo realmente recibido.
  if (details.requestHash !== requestHash) {
    return { ok: false, status: 401, code: 'unauthorized' };
  }

  // Marca temporal: el formato documentado por Google para JSON es
  // una cadena numérica (int64 como texto); por conveniencia también
  // se aceptan números enteros exactos. La conversión es estricta y
  // segura: cualquier otra forma se rechaza ANTES de calcular la
  // antigüedad (fail-closed).
  const timestamp = parsearTimestampMillis(details.timestampMillis);
  if (timestamp === null) {
    return { ok: false, status: 401, code: 'unauthorized' };
  }
  const nowMs = now();
  // Antigüedad y tolerancia futura: sin cambios (edad máxima
  // MAX_AGE_MS; futuro permitido FUTURE_TOLERANCE_MS).
  if (timestamp > nowMs + FUTURE_TOLERANCE_MS || nowMs - timestamp > MAX_AGE_MS) {
    return { ok: false, status: 401, code: 'unauthorized' };
  }

  // Aplicación reconocida por Play y con licencia válida.
  if (app.appRecognitionVerdict !== 'PLAY_RECOGNIZED') {
    return { ok: false, status: 401, code: 'unauthorized' };
  }
  if (app.licensingVerdict !== 'LICENSED') {
    return { ok: false, status: 401, code: 'unauthorized' };
  }

  // Integridad del dispositivo: debe incluir MEETS_DEVICE_INTEGRITY.
  const recognition = device.deviceRecognitionVerdict;
  if (!Array.isArray(recognition) || !recognition.includes('MEETS_DEVICE_INTEGRITY')) {
    return { ok: false, status: 401, code: 'unauthorized' };
  }

  // Veredictos usados solo para esta decisión: no se almacenan.
  return { ok: true };
}
