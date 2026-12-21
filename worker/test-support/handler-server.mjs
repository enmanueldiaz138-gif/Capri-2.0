/**
 * SERVIDOR DE INTEGRACIÓN app ↔ Worker (solo pruebas).
 *
 * Sirve por HTTP el MANEJADOR REAL del Worker
 * (`handleRequest` de `src/worker.js`) en 127.0.0.1 para que el
 * cliente REAL de la app (`CapriHttpClient`) se comunique con él
 * por encima de TCP, tal como en producción.
 *
 * ÚNICA frontera simulada: la llamada a la API de xAI (Grok), que
 * se inyecta mediante el mecanismo diseñado del Worker
 * (`deps.fetch`), con la forma REAL de la respuesta de xAI
 * (`choices[0].message.content`). Sin secretos reales y sin red.
 *
 * Esto NO es un mock del contrato app↔Worker: los cuerpos que
 * intercambian app y Worker son los del código real de ambos
 * lados, y la prueba detecta cualquier incompatibilidad real.
 *
 * USO:
 *   node handler-server.mjs <modo> [tokenEsperado] [grokTimeoutMs] [cuerpoRaw]
 *
 *   modos: ok | upstream-error | hang | empty | raw
 *   - ok:            Grok responde contenido válido ("saludos desde
 *                    el motor grok").
 *   - upstream-error: xAI responde HTTP 500.
 *   - hang:          xAI nunca responde (dispara el timeout de Grok).
 *   - empty:         xAI responde contenido vacío.
 *   - raw:           responde `cuerpoRaw` tal cual (200), para
 *                    comprobar el RECHAZO de cuerpos fuera del
 *                    contrato (incluida la forma antigua {"text"}).
 *
 * Imprime `LISTENING <puerto>` cuando está listo.
 * `GET /__captured` devuelve la última llamada a la frontera Grok
 * (URL, cabecera Authorization y cuerpo) para verificación.
 */

import http from 'node:http';
import { handleRequest } from '../src/worker.js';
import {
  conGoogleSimulado,
  payloadValido,
  SERVICE_ACCOUNT_JSON,
  AHORA_FIJO,
  sha256Base64Url
} from './integrity-helpers.mjs';

const MODE = process.argv[2] ?? 'ok';
// Token de integridad ESPERADO por el simulador de Google.
const EXPECTED_TOKEN = process.argv[3] ?? 'token-de-prueba-no-real';
const GROK_TIMEOUT_MS = process.argv[4] ?? '5000';
const RAW_BODY = process.argv[5] ?? '{}';

const ENV = {
  GROK_API_KEY: 'clave-de-prueba-no-real',
  GROK_API_URL: 'https://api.x.ai/v1/chat/completions',
  GROK_MODEL: 'grok-4.7',
  GROK_TIMEOUT_MS,
  GOOGLE_SERVICE_ACCOUNT_JSON: SERVICE_ACCOUNT_JSON,
  ALLOW_PERSONAL_CONTEXT: 'false'
};

/** Última llamada capturada en la frontera Grok (para /__captured). */
let captured = null;

/** Simulador de la API de xAI (frontera externa; forma real). */
function stubGrokFetch(url, init) {
  captured = {
    url,
    authorization: init?.headers?.Authorization ?? null,
    body: typeof init?.body === 'string' ? init.body : null
  };

  if (MODE === 'ok') {
    return Promise.resolve(new Response(JSON.stringify({
      id: 'chatcmpl-prueba',
      object: 'chat.completion',
      choices: [{
        index: 0,
        message: { role: 'assistant', content: 'saludos desde el motor grok' }
      }]
    }), { status: 200 }));
  }

  if (MODE === 'upstream-error') {
    return Promise.resolve(new Response('upstream boom', { status: 500 }));
  }

  if (MODE === 'empty') {
    return Promise.resolve(new Response(JSON.stringify({
      choices: [{ index: 0, message: { role: 'assistant', content: '' } }]
    }), { status: 200 }));
  }

  if (MODE === 'hang') {
    // Nunca responde; el AbortSignal del timeout de Grok la cancela.
    return new Promise((_resolve, reject) => {
      if (init?.signal) {
        init.signal.addEventListener('abort', () =>
          reject(init.signal.reason ?? new Error('abort'))
        );
      }
    });
  }

  return Promise.resolve(new Response('modo desconocido', { status: 500 }));
}

const server = http.createServer((req, res) => {
  const chunks = [];
  req.on('data', (chunk) => chunks.push(chunk));
  req.on('end', async () => {
    try {
      // Diagnóstico de la prueba de integración.
      if (req.method === 'GET' && req.url === '/__captured') {
        res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
        res.end(JSON.stringify(captured));
        return;
      }

      // Modo adversarial: cuerpo crudo fuera del contrato.
      if (MODE === 'raw') {
        res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
        res.end(RAW_BODY);
        return;
      }

      const body = Buffer.concat(chunks).toString('utf8');
      const headers = {};
      for (const [name, value] of Object.entries(req.headers)) {
        if (typeof value === 'string') headers[name] = value;
      }
      // Cabecera que en producción pone Cloudflare.
      headers['cf-connecting-ip'] = '127.0.0.1';

      const request = new Request('https://capri-bridge.test/', {
        method: req.method,
        headers,
        body: req.method === 'GET' || req.method === 'HEAD' ? undefined : body
      });

      const hash = await sha256Base64Url(body);
      const response = await handleRequest(request, ENV, {
        fetch: conGoogleSimulado(stubGrokFetch, {
          payload: payloadValido({ requestDetails: { requestHash: hash } }),
          // Como Google: un token distinto al esperado se rechaza.
          tokenEsperado: EXPECTED_TOKEN
        }),
        now: () => AHORA_FIJO
      });
      const responseBody = await response.text();
      const outHeaders = {};
      response.headers.forEach((value, name) => { outHeaders[name] = value; });
      res.writeHead(response.status, outHeaders);
      res.end(responseBody);
    } catch (error) {
      res.writeHead(500, { 'Content-Type': 'application/json; charset=utf-8' });
      res.end(JSON.stringify({ error: 'internal_error' }));
      // Diagnóstico solo en stderr del proceso de prueba.
      console.error(error);
    }
  });
});

server.listen(0, '127.0.0.1', () => {
  console.log(`LISTENING ${server.address().port}`);
});
