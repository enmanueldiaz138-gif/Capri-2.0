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
import { verify as verifyJwt } from 'node:crypto';

import {
  fetchGoogleSimulado,
  payloadValido,
  SERVICE_ACCOUNT,
  SERVICE_ACCOUNT_JSON,
  SERVICE_ACCOUNT_PUBLIC_KEY,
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
          timestampMillis: String(AHORA_FIJO - 10 * 60 * 1000)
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
          timestampMillis: String(AHORA_FIJO + 10 * 60 * 1000)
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

// ── CORRECCIÓN DE AUDITORÍA 1: OAuth de Google ─────────────────
//
// El endpoint OAuth es FIJO (https://oauth2.googleapis.com/token):
// el campo `token_uri` del JSON de credenciales no se usa jamás y
// un destino alternativo se RECHAZA. La aserción JWT firmada nunca
// puede enviarse a un servidor distinto del oficial de Google.

test('Corrección 1: un token_uri alternativo en las credenciales se rechaza sin enviar nada', async () => {
  const fetchImpl = fetchGoogleSimulado();
  const credencialesDesviadas = JSON.stringify({
    ...SERVICE_ACCOUNT,
    token_uri: 'https://evil.example/token'
  });

  const resultado = await verificar({
    env: { GOOGLE_SERVICE_ACCOUNT_JSON: credencialesDesviadas },
    fetchImpl
  });

  assert.equal(resultado.ok, false);
  assert.equal(resultado.status, 500);
  assert.equal(resultado.code, 'internal_error');
  assert.equal(
    fetchImpl.llamadas.length,
    0,
    'con un destino OAuth alterno no debe emitirse ninguna llamada'
  );
});

test('Corrección 1: la aserción firmada solo viaja al endpoint oficial de Google', async () => {
  const hash = await sha256Base64Url(CUERPO);
  const fetchImpl = fetchGoogleSimulado({
    payload: payloadValido({ requestDetails: { requestHash: hash } })
  });

  // Credenciales con el token_uri oficial (como las reales de Google).
  const resultado = await verificar({ fetchImpl });
  assert.deepEqual(resultado, { ok: true });

  const destinos = fetchImpl.llamadas.map((l) => l.url);
  assert.ok(destinos.length >= 2, 'OAuth + decode');
  for (const destino of destinos) {
    assert.ok(
      destino === SERVICE_ACCOUNT.token_uri ||
        destino.includes('playintegrity.googleapis.com'),
      `destino inesperado: ${destino}`
    );
    assert.ok(!destino.includes('evil.example'));
  }

  // La aserción JWT compromete como audiencia el endpoint oficial.
  const cuerpoOauth = String(fetchImpl.llamadas[0].init.body);
  const assertion = new URLSearchParams(cuerpoOauth).get('assertion');
  const payload = JSON.parse(
    Buffer.from(assertion.split('.')[1], 'base64url').toString('utf8')
  );
  assert.equal(payload.aud, 'https://oauth2.googleapis.com/token');

  // Ninguna llamada sigue redirecciones: ni la aserción firmada ni
  // el access token pueden ser reenviados a otro servidor.
  for (const llamada of fetchImpl.llamadas) {
    assert.equal(llamada.init.redirect, 'error');
  }
});

test('Corrección 1: un token_uri oficial idéntico al fijado se acepta', async () => {
  const hash = await sha256Base64Url(CUERPO);
  const resultado = await verificar({
    env: {
      GOOGLE_SERVICE_ACCOUNT_JSON: JSON.stringify({
        ...SERVICE_ACCOUNT,
        token_uri: 'https://oauth2.googleapis.com/token'
      })
    },
    fetchImpl: fetchGoogleSimulado({
      payload: payloadValido({ requestDetails: { requestHash: hash } })
    })
  });
  assert.deepEqual(resultado, { ok: true });
});

// ── CORRECCIÓN FINAL: EXPIRACIÓN DEL JWT DE ASERCIÓN ───────────
//
// `iat` es 60 s anterior al reloj y `exp` 3540 s posterior: la
// duración total (exp − iat) es EXACTAMENTE 3600 segundos. Nada
// más de la autenticación cambia.

function asercionDe(fetchImpl) {
  const cuerpoOauth = String(fetchImpl.llamadas[0].init.body);
  return new URLSearchParams(cuerpoOauth).get('assertion');
}

function claimsDe(assertion) {
  return JSON.parse(Buffer.from(assertion.split('.')[1], 'base64url').toString('utf8'));
}

test('Corrección JWT: iat = ahora−60, exp = ahora+3540 y duración exacta de 3600 s', async () => {
  const hash = await sha256Base64Url(CUERPO);
  const fetchImpl = fetchGoogleSimulado({
    payload: payloadValido({ requestDetails: { requestHash: hash } })
  });

  const resultado = await verificar({ fetchImpl });
  assert.deepEqual(resultado, { ok: true });

  const claims = claimsDe(asercionDe(fetchImpl));
  const ahora = Math.floor(AHORA_FIJO / 1000);

  assert.equal(claims.iat, ahora - 60, 'iat debe ser 60 s anterior al tiempo actual');
  assert.equal(claims.exp, ahora + 3540, 'exp debe ser 3540 s posterior al tiempo actual');
  assert.equal(claims.exp - claims.iat, 3600, 'la duración debe ser exactamente 3600 s');
});

test('Corrección JWT: la firma RS256 de la aserción sigue siendo válida', async () => {
  const hash = await sha256Base64Url(CUERPO);
  const fetchImpl = fetchGoogleSimulado({
    payload: payloadValido({ requestDetails: { requestHash: hash } })
  });
  await verificar({ fetchImpl });

  const assertion = asercionDe(fetchImpl);
  const [cabecera, carga, firma] = assertion.split('.');
  const valida = verifyJwt(
    'RSA-SHA256',
    Buffer.from(cabecera + '.' + carga, 'utf8'),
    SERVICE_ACCOUNT_PUBLIC_KEY,
    Buffer.from(firma, 'base64url')
  );
  assert.equal(valida, true);

  // La firma cubre también los claims de tiempo (mismo JWT).
  assert.deepEqual(Object.keys(claimsDe(assertion)).sort(),
    ['aud', 'exp', 'iat', 'iss', 'scope']);
});

test('Corrección JWT: se conserva el endpoint OAuth oficial y sin redirecciones', async () => {
  const hash = await sha256Base64Url(CUERPO);
  const fetchImpl = fetchGoogleSimulado({
    payload: payloadValido({ requestDetails: { requestHash: hash } })
  });
  await verificar({ fetchImpl });

  assert.equal(fetchImpl.llamadas[0].url, 'https://oauth2.googleapis.com/token');
  assert.equal(claimsDe(asercionDe(fetchImpl)).aud, 'https://oauth2.googleapis.com/token');
  for (const llamada of fetchImpl.llamadas) {
    assert.equal(llamada.init.redirect, 'error', 'ninguna llamada sigue redirecciones');
  }
});

test('Corrección JWT: los errores siguen provocando fallo seguro (fail-closed)', async () => {
  // Token rechazado por Google → 401.
  const rechazado = await verificar({
    fetchImpl: fetchGoogleSimulado({ decodeStatus: 401 })
  });
  assert.equal(rechazado.ok, false);
  assert.equal(rechazado.status, 401);

  // Credenciales ausentes → 500, sin llamadas.
  const fetchImpl = fetchGoogleSimulado();
  const sinCredenciales = await verificar({ env: {}, fetchImpl });
  assert.equal(sinCredenciales.ok, false);
  assert.equal(sinCredenciales.status, 500);
  assert.equal(fetchImpl.llamadas.length, 0);
});

// ── Corrección de auditoría: timestampMillis (formato documentado) ──
// Google documenta timestampMillis como cadena numérica JSON (int64
// como texto). La validación debe aceptar ese formato, aceptar por
// conveniencia números enteros exactos, y rechazar TODO lo demás de
// forma estricta sin debilitar antigüedad ni tolerancia futura.

test('Play Integrity 9d: una cadena numérica válida (formato documentado) se acepta', async () => {
  const hash = await sha256Base64Url(CUERPO);
  const resultado = await verificar({
    fetchImpl: fetchGoogleSimulado({
      payload: payloadValido({
        requestDetails: {
          requestHash: hash,
          timestampMillis: String(AHORA_FIJO - 1000)
        }
      })
    })
  });
  assert.deepEqual(resultado, { ok: true });
});

test('Play Integrity 9d2: un número entero exacto se acepta por conveniencia', async () => {
  const hash = await sha256Base64Url(CUERPO);
  const resultado = await verificar({
    fetchImpl: fetchGoogleSimulado({
      payload: payloadValido({
        requestDetails: {
          requestHash: hash,
          timestampMillis: AHORA_FIJO - 1000
        }
      })
    })
  });
  assert.deepEqual(resultado, { ok: true });
});

test('Play Integrity 9e: texto no numérico se rechaza siempre', async () => {
  const hash = await sha256Base64Url(CUERPO);
  for (const timestampMillis of [
    'hoy', '12.5', '1e3', '0x10', ' 123', '123 ', '+123', '-1', '00', '0123', 'NaN'
  ]) {
    const resultado = await verificar({
      fetchImpl: fetchGoogleSimulado({
        payload: payloadValido({
          requestDetails: { requestHash: hash, timestampMillis }
        })
      })
    });
    assert.equal(resultado.ok, false, `debe rechazar: ${JSON.stringify(timestampMillis)}`);
    assert.equal(resultado.status, 401);
  }
});

test('Play Integrity 9f: valores vacíos o de tipo inválido se rechazan', async () => {
  const hash = await sha256Base64Url(CUERPO);
  for (const timestampMillis of ['', ' ', null, undefined, true, false, {}, []]) {
    const resultado = await verificar({
      fetchImpl: fetchGoogleSimulado({
        payload: payloadValido({
          requestDetails: { requestHash: hash, timestampMillis }
        })
      })
    });
    assert.equal(resultado.ok, false, `debe rechazar: ${JSON.stringify(timestampMillis)}`);
    assert.equal(resultado.status, 401);
  }
});

test('Play Integrity 9g: cadenas demasiado antiguas o futuras se rechazan', async () => {
  const hash = await sha256Base64Url(CUERPO);
  // Justo fuera de los límites (edad máxima 300 s; futuro 60 s),
  // en el formato de cadena documentado.
  for (const timestampMillis of [
    String(AHORA_FIJO - 300_001),
    String(AHORA_FIJO + 60_001)
  ]) {
    const resultado = await verificar({
      fetchImpl: fetchGoogleSimulado({
        payload: payloadValido({
          requestDetails: { requestHash: hash, timestampMillis }
        })
      })
    });
    assert.equal(resultado.ok, false, `debe rechazar: ${timestampMillis}`);
    assert.equal(resultado.status, 401);
  }
});

test('Play Integrity 9h: números no finitos, no enteros o inseguros se rechazan', async () => {
  const hash = await sha256Base64Url(CUERPO);
  for (const timestampMillis of [
    123.5,
    NaN,
    Infinity,
    -Infinity,
    Number.MAX_SAFE_INTEGER + 1,
    '9007199254740993'
  ]) {
    const resultado = await verificar({
      fetchImpl: fetchGoogleSimulado({
        payload: payloadValido({
          requestDetails: { requestHash: hash, timestampMillis }
        })
      })
    });
    assert.equal(resultado.ok, false, `debe rechazar: ${String(timestampMillis)}`);
    assert.equal(resultado.status, 401);
  }
});

test('Play Integrity 9i: fechas fuera del rango válido se rechazan', async () => {
  const hash = await sha256Base64Url(CUERPO);
  for (const timestampMillis of [
    -1,
    253_402_300_799_999 + 1,
    '999999999999999'
  ]) {
    const resultado = await verificar({
      fetchImpl: fetchGoogleSimulado({
        payload: payloadValido({
          requestDetails: { requestHash: hash, timestampMillis }
        })
      })
    });
    assert.equal(resultado.ok, false, `debe rechazar: ${String(timestampMillis)}`);
    assert.equal(resultado.status, 401);
  }
});

test('Play Integrity 9j: el fallo del timestamp conserva el comportamiento fail-closed', async () => {
  // Con timestamp inválido NUNCA se acepta, aunque todo lo demás
  // del veredicto sea válido: la verificación termina en 401 sin
  // atajos ni degradación silenciosa.
  const hash = await sha256Base64Url(CUERPO);
  const resultado = await verificar({
    fetchImpl: fetchGoogleSimulado({
      payload: payloadValido({
        requestDetails: { requestHash: hash, timestampMillis: '1234567890abc' }
      })
    })
  });
  assert.deepEqual(resultado, { ok: false, status: 401, code: 'unauthorized' });
});
