/**
 * CAPRI ↔ GROK BRIDGE — PROTECCIÓN CONTRA ABUSO.
 *
 * Limitador de solicitudes en memoria (por aislamiento del Worker),
 * de tipo ventana fija, por dirección IP. Es una protección
 * "razonable" contra uso excesivo, sin recursos externos (sin KV,
 * sin Durable Objects): crear recursos en Cloudflare requiere
 * autorización adicional.
 *
 * Lo único que se guarda son contadores por IP. NO se guarda
 * ninguna conversación, mensaje, historial ni contexto.
 */

/**
 * @param {{limit: number, windowMs: number, now: () => number}} options
 */
export function createRateLimiter(options) {

  const limit = options.limit;
  const windowMs = options.windowMs;
  const now = options.now;

  /** @type {Map<string, {count: number, windowStart: number}>} */
  const windows = new Map();

  return {
    /**
     * @param {string} key identidad del cliente (IP).
     * @returns {{allowed: boolean, retryAfterSeconds: number}}
     */
    check(key) {

      const current = now();
      const entry = windows.get(key);

      if (entry === undefined || current - entry.windowStart >= windowMs) {
        windows.set(key, { count: 1, windowStart: current });
        prune(current);
        return { allowed: true, retryAfterSeconds: 0 };
      }

      entry.count += 1;

      if (entry.count > limit) {
        const retryAfterMs = entry.windowStart + windowMs - current;
        return {
          allowed: false,
          retryAfterSeconds: Math.max(1, Math.ceil(retryAfterMs / 1000))
        };
      }

      return { allowed: true, retryAfterSeconds: 0 };
    }
  };

  /** Acota la memoria: elimina ventanas ya caducadas. */
  function prune(current) {

    for (const [key, entry] of windows) {
      if (current - entry.windowStart >= windowMs) {
        windows.delete(key);
      }
    }
  }
}

/**
 * Presupuesto de consumo del motor (llamadas a Grok) por ventana
 * diaria (UTC), en memoria y POR AISLANTE del Worker.
 *
 * Acota el coste máximo que puede generar el abuso (incluido el
 * de IPs distribuidas que eluden el límite por IP). NO es una
 * cuota global exacta: cada aislante lleva su propio contador y
 * la plataforma puede crear varios. La cuota global debe acotarse
 * también con límites de gasto en la cuenta de xAI (ver README).
 *
 * Solo se guarda un contador numérico: ninguna conversación,
 * mensaje, historial ni contexto.
 *
 * @param {{now: () => number}} options reloj inyectable.
 */
export function createRequestBudget(options) {

  const now = options.now;

  let day = -1;
  let used = 0;

  return {
    /**
     * Consume una unidad del presupuesto del día en curso.
     *
     * @param {number} dailyLimit máximo de llamadas por día.
     * @returns {{allowed: boolean, retryAfterSeconds: number}}
     */
    consume(dailyLimit) {

      const current = now();
      const currentDay = Math.floor(current / 86_400_000);

      if (currentDay !== day) {
        day = currentDay;
        used = 0;
      }

      if (used >= dailyLimit) {
        const nextDayStart = (currentDay + 1) * 86_400_000;
        return {
          allowed: false,
          retryAfterSeconds: Math.max(
            1,
            Math.ceil((nextDayStart - current) / 1000)
          )
        };
      }

      used += 1;
      return { allowed: true, retryAfterSeconds: 0 };
    }
  };
}
