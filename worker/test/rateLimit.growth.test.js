/**
 * PRUEBAS DE CRECIMIENTO DEL MAPA del rate limiter (hallazgo H3 de
 * la etapa de endurecimiento).
 *
 * Comprueba que:
 *
 *  - el número de ENTRADAS ACTIVAS tiene un tope (hoy crece sin
 *    límite con cada IP distinta: riesgo de memoria del aislante →
 *    reinicio → pérdida de contadores → elusión de los límites),
 *  - las entradas caducadas se eliminan realmente (reclamación),
 *  - una limpieza o un mapa lleno NUNCA expulsan contadores
 *    todavía válidos,
 *  - una limpieza jamás reabre ventanas ni permite eludir el
 *    límite de solicitudes.
 *
 * Todo con reloj falso y microtareas (sin temporizadores reales).
 */

import { test } from 'node:test';
import assert from 'node:assert/strict';

import { createRateLimiter } from '../src/rateLimit.js';

function crear({ limit = 10, windowMs = 60_000, maxKeys, reloj }) {
  return createRateLimiter({ limit, windowMs, now: () => reloj.t, maxKeys });
}

test('el mapa de claves activas tiene tope y niega claves nuevas al llenarse', async () => {

  // DEFECTO demostrado por esta prueba (hallazgo H3): sin tope de
  // claves activas, cada IP distinta añade una entrada sin límite.
  // Con `maxKeys`, la entrada NUEVA se niega (fail-closed) cuando el
  // mapa está lleno: jamás se expulsa un contador activo para hacer
  // sitio (eso reabriría su ventana).
  const reloj = { t: 1_000 };
  const limiter = crear({ limit: 10, maxKeys: 5, reloj });

  for (let i = 1; i <= 5; i += 1) {
    assert.equal(limiter.check(`ip-${i}`).allowed, true, `ip-${i} debe entrar`);
  }

  for (let i = 6; i <= 10; i += 1) {
    const r = limiter.check(`ip-${i}`);
    assert.equal(r.allowed, false, `ip-${i} no debe caber en un mapa lleno`);
    assert.ok(r.retryAfterSeconds > 0);
  }
});

test('las entradas caducadas se eliminan realmente y liberan sitio', () => {

  const reloj = { t: 1_000 };
  const limiter = crear({ limit: 10, maxKeys: 3, reloj });

  // El mapa se llena con 3 ventanas que caducarán.
  assert.equal(limiter.check('vieja-1').allowed, true);
  assert.equal(limiter.check('vieja-2').allowed, true);
  assert.equal(limiter.check('vieja-3').allowed, true);
  assert.equal(limiter.check('nueva-0').allowed, false);

  // Tras caducar, las entradas se reclaman: la nueva entra y las
  // viejas vuelven a tener ventana propia (renovación legítima).
  reloj.t += 60_000;
  assert.equal(limiter.check('nueva-1').allowed, true);
  assert.equal(limiter.check('vieja-1').allowed, true);
});

test('un mapa lleno nunca expulsa contadores activos', () => {

  const reloj = { t: 1_000 };
  const limiter = crear({ limit: 3, maxKeys: 3, reloj });

  // 'a' consume 2 de 3; 'b' y 'c' ocupan el resto del mapa.
  assert.equal(limiter.check('a').allowed, true);
  assert.equal(limiter.check('a').allowed, true);
  assert.equal(limiter.check('b').allowed, true);
  assert.equal(limiter.check('c').allowed, true);

  // Tormenta de intentos de claves nuevas: todos negados a cota.
  for (let i = 0; i < 20; i += 1) {
    assert.equal(limiter.check(`intrusa-${i}`).allowed, false);
  }

  // 'a' conserva EXACTAMENTE su contador: le queda 1 de su cuota y
  // después se agota. Si la expulsión la hubiera borrado, podría
  // empezar de nuevo (elusión del límite).
  assert.equal(limiter.check('a').allowed, true);
  assert.equal(limiter.check('a').allowed, false);
});

test('una ip agotada sigue agotada tras limpiezas y churn', () => {

  const reloj = { t: 1_000 };
  const limiter = crear({ limit: 2, maxKeys: 8, reloj });

  assert.equal(limiter.check('agotada').allowed, true);
  assert.equal(limiter.check('agotada').allowed, true);
  assert.equal(limiter.check('agotada').allowed, false);

  // Churn de claves caducadas que provoca limpiezas (prune) mientras
  // la ventana de 'agotada' sigue vigente.
  limiter.check('ruido-1');
  reloj.t += 30_000;
  limiter.check('ruido-2');
  reloj.t += 29_000; // t+59s: la ventana de 'agotada' (t0) sigue viva
  assert.equal(limiter.check('ruido-3').allowed, true);
  assert.equal(limiter.check('ruido-4').allowed, true);

  // Ninguna limpieza reabrió la ventana de 'agotada'.
  assert.equal(limiter.check('agotada').allowed, false);
});

test('el churn concurrente no permite superar el límite por ventana', async () => {

  const reloj = { t: 1_000 };
  const limiter = crear({ limit: 5, windowMs: 60_000, maxKeys: 50, reloj });

  // 40 comprobaciones intercaladas de una IP legítima mezcladas con
  // churn de otras claves (que provocan limpiezas al crearse y al
  // caducar). La IP legítima nunca supera su límite por ventana.
  const tareas = [];
  for (let i = 0; i < 40; i += 1) {
    tareas.push(Promise.resolve().then(() => ({ clave: 'legitima', r: limiter.check('legitima') })));
    tareas.push(Promise.resolve().then(() => ({ clave: 'churn', r: limiter.check(`churn-${i}`) })));
    if (i === 20) {
      tareas.push(Promise.resolve().then(() => { reloj.t += 60_000; return { clave: 'reloj' }; }));
    }
  }
  const resultados = await Promise.all(tareas);
  const permitidas = resultados
    .filter((x) => x.clave === 'legitima')
    .filter((x) => x.r.allowed).length;

  // Como mucho `limit` por cada ventana observada (2 ventanas).
  assert.ok(permitidas <= 10, `permitidas=${permitidas}`);
});
