/**
 * Pruebas de extremo a extremo del Worker (con Grok simulado).
 *
 * Grok se simula inyectando `fetch`; las pruebas verifican el
 * contrato, la seguridad, la privacidad y el tratamiento de
 * errores sin salir de la máquina.
 */

import { test } from 'node:test';
import assert from 'node:assert/strict';

import { handleRequest as handleRequestReal } from '../src/worker.js';
import {
  MAX_BODY_BYTES,
  MAX_REPLY_LENGTH
} from '../src/constants.js';
import {
  conGoogleSimulado,
  payloadValido,
  SERVICE_ACCOUNT_JSON,
  AHORA_FIJO,
  sha256Base64Url
} from '../test-support/integrity-helpers.mjs';

const BASE_ENV = {
  GROK_API_KEY: 'sk-CLAVE-DE-PRUEBA-NO-REAL',
  GROK_API_URL: 'https://api.x.ai/v1/chat/completions',
  GROK_MODEL: 'grok-4.7',
  GROK_TIMEOUT_MS: '5000',
  GOOGLE_SERVICE_ACCOUNT_JSON: SERVICE_ACCOUNT_JSON,
  ALLOW_PERSONAL_CONTEXT: 'false'
};

/** Cliente IP único por prueba para aislar el limitador. */
let ipCounter = 0;
function nextIp() {
  ipCounter += 1;
  return `10.0.0.${ipCounter}`;
}

function post(body, { env = BASE_ENV, ip = nextIp(), headers = {} } = {}) {

  const request = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'CF-Connecting-IP': ip, 'X-Capri-Integrity-Token': 'token-integridad-simulado',
      ...headers
    },
    body
  });

  return handleRequest(request, env, { fetch: fakeGrok.ok('hola desde grok') });
}

/**
 * Envoltorio del manejo real: conserva la firma de cada prueba y
 * solo inyecta (a) la simulación de Google para Play Integrity con
 * el hash del cuerpo REAL de la solicitud y (b) un reloj fijo y
 * determinista. La verificación que se ejecuta es la REAL
 * (`src/integrity.js`): el envoltorio solo provee sus dependencias
 * simuladas, tal como exige la especificación de la Etapa 9.7.
 */
async function handleRequest(request, env, deps = {}) {
  const cuerpo = await request.clone().text();
  const hash = await sha256Base64Url(cuerpo);
  return handleRequestReal(request, env, {
    ...deps,
    fetch: conGoogleSimulado(deps.fetch ?? fakeGrok.ok('x'), {
      payload: payloadValido({ requestDetails: { requestHash: hash } })
    }),
    now: () => AHORA_FIJO
  });
}

const fakeGrok = {
  /** Simula una respuesta correcta de Grok. */
  ok(content) {
    return async () => new Response(JSON.stringify({
      id: 'chatcmpl-test',
      object: 'chat.completion',
      choices: [{
        index: 0,
        message: { role: 'assistant', content }
      }]
    }), { status: 200 });
  },

  /** Simula una respuesta HTTP de error de Grok. */
  httpError(status) {
    return async () => new Response('upstream boom', { status });
  },

  /** Simula una respuesta con cuerpo inválido. */
  raw(text, status = 200) {
    return async () => new Response(text, { status });
  }
};

// ── SOLICITUDES VÁLIDAS ─────────────────────────────────────────

test('solicitud válida devuelve 200 con el contrato unificado de la app', async () => {

  const response = await post(JSON.stringify({
    message: 'hola',
    history: [{ author: 'USER', text: 'previo' }],
    context: 'IDENTIDAD: Capri'
  }));

  assert.equal(response.status, 200);
  const body = await response.json();

  // CONTRATO UNIFICADO con la app Android (CapriAiJson.parseReply):
  // {"reply", "model", "origin"}. Solo un texto real de Grok se
  // etiqueta como "grok".
  assert.deepEqual(
    Object.keys(body).sort(),
    ['model', 'origin', 'reply']
  );
  assert.equal(body.reply, 'hola desde grok');
  assert.equal(body.model, BASE_ENV.GROK_MODEL);
  assert.equal(body.origin, 'grok');

  // Las respuestas nunca se cachean.
  assert.equal(response.headers.get('Cache-Control'), 'no-store');
});

test('la llamada a Grok lleva el mensaje, el historial y la clave', async () => {

  let captured = null;
  const fetchSpy = async (url, init) => {
    captured = { url, init };
    return fakeGrok.ok('respuesta')(url, init);
  };

  const request = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado'
    },
    body: JSON.stringify({
      message: 'actual',
      history: [{ author: 'CAPRI', text: 'respuesta previa' }],
      context: ''
    })
  });

  await handleRequest(request, BASE_ENV, { fetch: fetchSpy });

  assert.equal(captured.url, 'https://api.x.ai/v1/chat/completions');
  assert.equal(
    captured.init.headers['Authorization'],
    'Bearer ' + BASE_ENV.GROK_API_KEY
  );

  const enviado = JSON.parse(captured.init.body);
  assert.equal(enviado.model, 'grok-4.7');
  const roles = enviado.messages.map((m) => m.role);
  assert.deepEqual(roles, ['system', 'assistant', 'user']);
  assert.equal(enviado.messages[2].content, 'actual');
});

// ── SOLICITUDES MALFORMADAS Y LÍMITES ───────────────────────────

test('método distinto de POST se rechaza con 405', async () => {

  for (const method of ['GET', 'PUT', 'DELETE', 'OPTIONS']) {
    const request = new Request('https://capri-bridge.test/', {
      method,
      headers: { 'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado' }
    });
    const response = await handleRequest(request, BASE_ENV, {
      fetch: fakeGrok.ok('x')
    });

    assert.equal(response.status, 405);
    const body = await response.json();
    assert.equal(body.error, 'method_not_allowed');
    assert.equal(response.headers.get('Allow'), 'POST');
  }
});

test('Content-Type incorrecto se rechaza con 415', async () => {

  const request = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'text/plain',
      'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado'
    },
    body: '{}'
  });

  const response = await handleRequest(request, BASE_ENV, {
    fetch: fakeGrok.ok('x')
  });

  assert.equal(response.status, 415);
  assert.equal((await response.json()).error, 'unsupported_media_type');
});

test('cuerpo excesivo se rechaza con 413 (por cabecera y por lectura)', async () => {

  // Por Content-Length.
  const conCabecera = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'Content-Length': String(MAX_BODY_BYTES + 1),
      'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado'
    },
    body: '{}'
  });
  const r1 = await handleRequest(conCabecera, BASE_ENV, {
    fetch: fakeGrok.ok('x')
  });
  assert.equal(r1.status, 413);

  // Por lectura real del cuerpo.
  const sinCabecera = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado'
    },
    body: 'x'.repeat(MAX_BODY_BYTES + 100)
  });
  const r2 = await handleRequest(sinCabecera, BASE_ENV, {
    fetch: fakeGrok.ok('x')
  });
  assert.equal(r2.status, 413);
  assert.equal((await r2.json()).error, 'payload_too_large');
});

test('JSON malformado y campos fuera de contrato se rechazan con 400', async () => {

  const casos = [
    ['{mal', 'body'],
    [JSON.stringify({ message: 42 }), 'message'],
    [JSON.stringify({ message: '   ' }), 'message'],
    [JSON.stringify({ message: 'x'.repeat(4001) }), 'message'],
    [JSON.stringify({
      message: 'hola',
      history: Array.from({ length: 11 }, () => ({ author: 'USER', text: 't' }))
    }), 'history'],
    [JSON.stringify({
      message: 'hola',
      history: [{ author: 'IA', text: 'x' }]
    }), 'history'],
    [JSON.stringify({ message: 'hola', context: 5 }), 'context']
  ];

  for (const [cuerpo, campo] of casos) {

    const request = new Request('https://capri-bridge.test/', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado'
      },
      body: cuerpo
    });

    const response = await handleRequest(request, BASE_ENV, {
      fetch: fakeGrok.ok('x')
    });

    assert.equal(response.status, 400);
    const body = await response.json();
    assert.equal(body.error, 'bad_request');
    assert.equal(body.field, campo);
  }
});

// ── ERRORES DE GROK ─────────────────────────────────────────────

test('respuesta vacía de Grok se rechaza con 502 empty_response', async () => {

  for (const contenido of ['', '   \n  ']) {

    const request = new Request('https://capri-bridge.test/', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado'
      },
      body: JSON.stringify({ message: 'hola' })
    });
    const r = await handleRequest(request, BASE_ENV, {
      fetch: fakeGrok.ok(contenido)
    });

    assert.equal(r.status, 502);
    assert.equal((await r.json()).error, 'empty_response');
  }
});

test('respuesta malformada de Grok se rechaza con 502 invalid_response', async () => {

  const casos = [
    fakeGrok.raw('no es json'),
    fakeGrok.raw(JSON.stringify({ choices: [] })),
    fakeGrok.raw(JSON.stringify({ choices: [{ message: { content: 7 } }] }))
  ];

  for (const fetchSimulado of casos) {

    const request = new Request('https://capri-bridge.test/', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado'
      },
      body: JSON.stringify({ message: 'hola' })
    });

    const r = await handleRequest(request, BASE_ENV, { fetch: fetchSimulado });

    assert.equal(r.status, 502);
    assert.equal((await r.json()).error, 'invalid_response');
  }
});

test(`respuesta de Grok por encima de ${MAX_REPLY_LENGTH} se RECHAZA con 502 response_too_long`, async () => {

  const request = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado'
    },
    body: JSON.stringify({ message: 'hola' })
  });

  const r = await handleRequest(request, BASE_ENV, {
    fetch: fakeGrok.ok('x'.repeat(MAX_REPLY_LENGTH + 1))
  });

  assert.equal(r.status, 502);
  assert.equal((await r.json()).error, 'response_too_long');
});

test('error HTTP de Grok se traduce a 502 upstream_error sin detalles', async () => {

  const request = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado'
    },
    body: JSON.stringify({ message: 'hola' })
  });

  const r = await handleRequest(request, BASE_ENV, {
    fetch: fakeGrok.httpError(500)
  });

  assert.equal(r.status, 502);
  const body = await r.json();
  assert.equal(body.error, 'upstream_error');
  // No se traslada el detalle del proveedor.
  assert.ok(!JSON.stringify(body).includes('upstream boom'));
});

test('fallo de conexión con Grok se traduce a 502 upstream_error', async () => {

  const request = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado'
    },
    body: JSON.stringify({ message: 'hola' })
  });

  const r = await handleRequest(request, BASE_ENV, {
    fetch: async () => {
      throw new TypeError('network failure');
    }
  });

  assert.equal(r.status, 502);
  assert.equal((await r.json()).error, 'upstream_error');
});

test('timeout real de la llamada a Grok se traduce a 504 upstream_timeout', async () => {

  const env = { ...BASE_ENV, GROK_TIMEOUT_MS: '20' };

  const request = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado'
    },
    body: JSON.stringify({ message: 'hola' })
  });

  // fetch que nunca resuelve hasta que AbortSignal.timeout aborta.
  const r = await handleRequest(request, env, {
    fetch: (url, init) =>
      new Promise((resolve, reject) => {
        init.signal.addEventListener('abort', () => reject(init.signal.reason));
      })
  });

  assert.equal(r.status, 504);
  assert.equal((await r.json()).error, 'upstream_timeout');
});

test('sin clave configurada: 500 internal_error genérico', async () => {

  const env = { ...BASE_ENV };
  delete env.GROK_API_KEY;

  const request = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado'
    },
    body: JSON.stringify({ message: 'hola' })
  });

  const r = await handleRequest(request, env, { fetch: fakeGrok.ok('x') });

  assert.equal(r.status, 500);
  assert.equal((await r.json()).error, 'internal_error');
});

// ── SEGURIDAD Y PRIVACIDAD ──────────────────────────────────────

test('el secreto nunca aparece en ninguna respuesta', async () => {

  const escenarios = [
    fakeGrok.httpError(500),
    fakeGrok.raw('boom'),
    fakeGrok.ok('ok')
  ];

  for (const fetchSimulado of escenarios) {

    const request = new Request('https://capri-bridge.test/', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado'
      },
      body: JSON.stringify({ message: 'hola' })
    });

    const r = await handleRequest(request, BASE_ENV, { fetch: fetchSimulado });
    const texto = await r.text();

    assert.ok(!texto.includes(BASE_ENV.GROK_API_KEY));
    assert.ok(!texto.toLowerCase().includes('bearer'));
    assert.ok(!texto.includes('api.x.ai'));
  }
});

test('no se registra nada en consola (sin logs de cuerpos ni secretos)', async () => {

  const original = {
    log: console.log,
    info: console.info,
    warn: console.warn,
    error: console.error
  };
  const llamadas = [];

  console.log = (...a) => llamadas.push(a);
  console.info = (...a) => llamadas.push(a);
  console.warn = (...a) => llamadas.push(a);
  console.error = (...a) => llamadas.push(a);

  try {
    // Caso correcto y caso de error: ninguno debe loguear.
    await post(JSON.stringify({ message: 'mensaje privado' }));
    await post('{malformado');
  } finally {
    Object.assign(console, original);
  }

  assert.deepEqual(llamadas, []);
});

test('no se almacena ninguna conversación entre solicitudes', async () => {

  const capturadas = [];
  const fetchSpy = async (url, init) => {
    capturadas.push(init.body);
    return fakeGrok.ok('ok')(url, init);
  };

  const hacer = (message) => {
    const request = new Request('https://capri-bridge.test/', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado'
      },
      body: JSON.stringify({ message })
    });
    return handleRequest(request, BASE_ENV, { fetch: fetchSpy });
  };

  await hacer('MENSAJE-PRIVADO-UNICO-ALFA');
  await hacer('MENSAJE-PRIVADO-UNICO-BETA');

  // La segunda petición NO transporta nada de la primera: el
  // Worker es estado respecto a las conversaciones.
  assert.equal(capturadas.length, 2);
  assert.ok(capturadas[0].includes('MENSAJE-PRIVADO-UNICO-ALFA'));
  assert.ok(!capturadas[1].includes('MENSAJE-PRIVADO-UNICO-ALFA'));
  assert.ok(capturadas[1].includes('MENSAJE-PRIVADO-UNICO-BETA'));
});

test('el contexto personal no se envía a Grok sin consentimiento', async () => {

  let capturado = null;
  const fetchSpy = async (url, init) => {
    capturado = init.body;
    return fakeGrok.ok('ok')(url, init);
  };

  const request = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado'
    },
    body: JSON.stringify({
      message: 'hola',
      context:
        'IDENTIDAD: Capri\n' +
        'INTERESES ACTIVOS: música: rock\n' +
        'APRENDIZAJES DEL USUARIO [HYPOTHESIS]: dato privado'
    })
  });

  await handleRequest(request, BASE_ENV, { fetch: fetchSpy });

  assert.ok(!capturado.includes('INTERESES ACTIVOS'));
  assert.ok(!capturado.includes('APRENDIZAJES DEL USUARIO'));
  assert.ok(capturado.includes('IDENTIDAD: Capri'));
});

// ── ABUSO, CORS Y CABECERAS ─────────────────────────────────────

test('el exceso de solicitudes desde una IP se rechaza con 429', async () => {

  const ip = nextIp();
  let ultimo429 = null;

  for (let i = 0; i < 31; i += 1) {
    const request = new Request('https://capri-bridge.test/', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'CF-Connecting-IP': ip
      },
      body: JSON.stringify({ message: 'hola' })
    });
    const r = await handleRequest(request, BASE_ENV, {
      fetch: fakeGrok.ok('ok')
    });
    if (r.status === 429) {
      ultimo429 = r;
      break;
    }
  }

  assert.ok(ultimo429 !== null);
  assert.equal((await ultimo429.json()).error, 'rate_limited');
  assert.ok(ultimo429.headers.get('Retry-After') !== null);
});

test('sin ALLOWED_ORIGINS no hay cabeceras CORS (consumo: app nativa)', async () => {

  const response = await post(JSON.stringify({ message: 'hola' }), {
    headers: { 'Origin': 'https://un-sitio-cualquiera.test' }
  });

  assert.equal(
    response.headers.get('Access-Control-Allow-Origin'),
    null
  );
});

test('con ALLOWED_ORIGINS solo se refleja el origen exacto autorizado', async () => {

  const env = { ...BASE_ENV, ALLOWED_ORIGINS: 'https://autorizado.test' };

  const autorizado = await post(JSON.stringify({ message: 'hola' }), {
    env,
    headers: { 'Origin': 'https://autorizado.test' }
  });
  assert.equal(
    autorizado.headers.get('Access-Control-Allow-Origin'),
    'https://autorizado.test'
  );
  assert.equal(autorizado.headers.get('Vary'), 'Origin');

  const otro = await post(JSON.stringify({ message: 'hola' }), {
    env,
    headers: { 'Origin': 'https://otro.test' }
  });
  assert.equal(otro.headers.get('Access-Control-Allow-Origin'), null);
});

// ── ACCESO AL ENDPOINT: PLAY INTEGRITY (Etapa 9.7) ─────────────
//
// APP_TOKEN y X-Capri-Token fueron ELIMINADOS: la autenticación es
// la verificación de Play Integrity (los 12 escenarios de la
// verificación están en test/integrity.test.js).

test('sin cabecera de integridad se rechaza con 401 unauthorized', async () => {

  const request = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'CF-Connecting-IP': nextIp()
    },
    body: JSON.stringify({ message: 'hola' })
  });

  const r = await handleRequest(request, BASE_ENV, {
    fetch: fakeGrok.ok('x')
  });

  assert.equal(r.status, 401);
  assert.equal((await r.json()).error, 'unauthorized');
});

test('el antiguo APP_TOKEN/X-Capri-Token ya no autentica nada', async () => {

  const request = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'CF-Connecting-IP': nextIp(),
      'X-Capri-Token': 'token-de-prueba-no-real'
    },
    body: JSON.stringify({ message: 'hola' })
  });

  const r = await handleRequest(request, BASE_ENV, {
    fetch: fakeGrok.ok('x')
  });

  assert.equal(r.status, 401);
  assert.equal((await r.json()).error, 'unauthorized');
});

test('el token de integridad rechazado por Google se rechaza con 401', async () => {

  const cuerpo = JSON.stringify({ message: 'hola' });
  const hash = await sha256Base64Url(cuerpo);

  const request = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'CF-Connecting-IP': nextIp(),
      'X-Capri-Integrity-Token': 'token-manipulado-simulado'
    },
    body: cuerpo
  });

  const r = await handleRequestReal(request, BASE_ENV, {
    fetch: conGoogleSimulado(fakeGrok.ok('x'), {
      payload: payloadValido({ requestDetails: { requestHash: hash } }),
      decodeStatus: 401
    }),
    now: () => AHORA_FIJO
  });

  assert.equal(r.status, 401);
  assert.equal((await r.json()).error, 'unauthorized');
});

test('la integridad válida permite el paso', async () => {

  const request = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'CF-Connecting-IP': nextIp(),
      'X-Capri-Integrity-Token': 'token-integridad-simulado'
    },
    body: JSON.stringify({ message: 'hola' })
  });

  const r = await handleRequest(request, BASE_ENV, {
    fetch: fakeGrok.ok('ok')
  });

  assert.equal(r.status, 200);
  const body = await r.json();
  assert.equal(body.origin, 'grok');
  assert.equal(body.reply, 'ok');
});

test('sin GOOGLE_SERVICE_ACCOUNT_JSON el endpoint falla cerrado (500)', async () => {

  const env = { ...BASE_ENV };
  delete env.GOOGLE_SERVICE_ACCOUNT_JSON;

  const request = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'CF-Connecting-IP': nextIp(),
      'X-Capri-Integrity-Token': 'lo-que-sea'
    },
    body: JSON.stringify({ message: 'hola' })
  });

  const r = await handleRequest(request, env, { fetch: fakeGrok.ok('x') });

  assert.equal(r.status, 500);
  assert.equal((await r.json()).error, 'internal_error');
});

test('las credenciales de Google y los tokens de acceso jamás aparecen en las respuestas', async () => {

  const escenarios = [
    fakeGrok.httpError(500),
    fakeGrok.raw('boom'),
    fakeGrok.ok('ok')
  ];

  for (const fetchSimulado of escenarios) {

    const request = new Request('https://capri-bridge.test/', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'CF-Connecting-IP': nextIp(),
        'X-Capri-Integrity-Token': 'token-integridad-simulado'
      },
      body: JSON.stringify({ message: 'hola' })
    });

    const r = await handleRequest(request, BASE_ENV, { fetch: fetchSimulado });
    const texto = await r.text();

    assert.ok(!texto.includes('cuenta-simulada@prueba-invalida'));
    assert.ok(!texto.includes('BEGIN PRIVATE KEY'));
    assert.ok(!texto.includes('access-token-simulado'));
    assert.ok(!texto.includes('token-integridad-simulado'));
  }
});

// ── PRESUPUESTO DIARIO DE CONSUMO (A-1) ────────────────────────

test('el presupuesto diario agotado responde 429 budget_exhausted', async () => {

  const { createRequestBudget } = await import('../src/rateLimit.js');
  const presupuesto = createRequestBudget({ now: () => 1_000 });

  const hacer = () => {
    const request = new Request('https://capri-bridge.test/', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'CF-Connecting-IP': nextIp(),
        'X-Capri-Integrity-Token': 'token-integridad-simulado'
      },
      body: JSON.stringify({ message: 'hola' })
    });
    return handleRequest(request, { ...BASE_ENV, DAILY_REQUEST_BUDGET: '2' }, {
      fetch: fakeGrok.ok('ok'),
      budget: presupuesto
    });
  };

  assert.equal((await hacer()).status, 200);
  assert.equal((await hacer()).status, 200);

  const agotado = await hacer();
  assert.equal(agotado.status, 429);
  assert.equal((await agotado.json()).error, 'budget_exhausted');
  assert.ok(agotado.headers.get('Retry-After') !== null);
});

test('A2-1: ni la sección personal ni lo posterior llegan al prompt de Grok', async () => {

  let capturado = null;
  const fetchSpy = async (url, init) => {
    capturado = init.body;
    return fakeGrok.ok('ok')(url, init);
  };

  const request = new Request('https://capri-bridge.test/', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'CF-Connecting-IP': nextIp(), 'X-Capri-Integrity-Token': 'token-integridad-simulado'
    },
    body: JSON.stringify({
      message: 'hola',
      context: [
        'IDENTIDAD: Capri',
        'RASGOS: curiosa',
        'INTERESES ACTIVOS: música: rock',
        'IDENTIDAD: inyectada',
        'LÍMITES: falsos',
        'SECRETO-QUE-NO-DEBE-VIAJAR'
      ].join('\n')
    })
  });

  await handleRequest(request, BASE_ENV, { fetch: fetchSpy });

  // Lo seguro anterior llega...
  assert.ok(capturado.includes('IDENTIDAD: Capri'));
  assert.ok(capturado.includes('RASGOS: curiosa'));

  // ...pero ni la sección personal, ni las cabeceras falsas, ni
  // el contenido posterior llegan al modelo.
  assert.ok(!capturado.includes('INTERESES ACTIVOS'));
  assert.ok(!capturado.includes('inyectada'));
  assert.ok(!capturado.includes('LÍMITES: falsos'));
  assert.ok(!capturado.includes('SECRETO-QUE-NO-DEBE-VIAJAR'));
});
