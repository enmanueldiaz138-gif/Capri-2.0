/**
 * CAPRI ↔ GROK BRIDGE — CONSTRUCCIÓN DEL PROMPT.
 *
 * PRINCIPIO: la personalidad e identidad de CAPRI pertenecen a la
 * aplicación, no a Grok. El Worker solo ensambla un prompt
 * funcional: el contexto operativo que la app envía (identidad,
 * rasgos, estilo, límites) más el diálogo reciente. El preámbulo
 * es de FORMATO y comportamiento del motor, nunca de personalidad.
 *
 * PRIVACIDAD: el contexto se usa ÚNICAMENTE para construir este
 * prompt de la petición en curso. No se almacena, no se registra
 * y no se utiliza para otros fines.
 *
 * CONSENTIMIENTO (auditoría M-3, pendiente): no se asume que la
 * aplicación haya resuelto el consentimiento de cada dato. Por
 * eso, por defecto, las secciones con información personal del
 * usuario (intereses, experiencias, aprendizajes) se ELIMINAN del
 * contexto antes de enviarlo a Grok. Solo se incluyen si el
 * operador activa explícitamente ALLOW_PERSONAL_CONTEXT=true,
 * cosa que no debe ocurrir antes de resolver M-3.
 */

// Secciones personales que la app puede incluir en `context`
// (formato de core/CapriCore.kt → buildAssistantContext).
const PERSONAL_SECTION_PREFIXES = [
  'INTERESES ACTIVOS:',
  'EXPERIENCIAS CONFIRMADAS:',
  'APRENDIZAJES DEL USUARIO'
];

/**
 * Filtra las secciones personales del contexto.
 *
 * @param {string} context contexto tal y como lo envía la app.
 * @param {boolean} allowPersonal true solo tras resolver M-3.
 * @returns {string} contexto sin secciones personales si no hay
 *   consentimiento resuelto.
 */
export function filterContext(context, allowPersonal) {

  if (allowPersonal === true) {
    return context;
  }

  return context
    .split('\n')
    .filter((line) => {
      const trimmed = line.trimStart();
      return !PERSONAL_SECTION_PREFIXES.some(
        (prefix) => trimmed.startsWith(prefix)
      );
    })
    .join('\n');
}

/**
 * Preámbulo del motor: SOLO formato y comportamiento de
 * generación de texto. La identidad y el tono los define la
 * aplicación a través del contexto operativo.
 */
export const ENGINE_PREAMBLE =
  'Eres el motor de texto de una asistente digital. ' +
  'Genera ÚNICAMENTE el texto de la respuesta, sin comillas, ' +
  'sin formato markdown y sin comentarios meta. ' +
  'No ejecutas acciones, no usas herramientas y no tienes ' +
  'permisos: solo generas texto. ' +
  'La identidad, el tono y el estilo los define el contexto ' +
  'operativo cuando existe; sin contexto, responde de forma ' +
  'útil y neutral. ' +
  'No inventes recuerdos ni experiencias y distingue hechos de ' +
  'hipótesis. ' +
  'Responde en el idioma del mensaje del usuario.';

/**
 * Construye la lista de mensajes para la API de Grok.
 *
 * @param {{message: string, history: Array<{author: string, text: string}>, context: string}} request
 *   solicitud ya validada.
 * @param {{allowPersonalContext?: boolean}} options
 * @returns {Array<{role: string, content: string}>}
 */
export function buildMessages(request, options = {}) {

  const allowPersonal = options.allowPersonalContext === true;
  const context = filterContext(request.context, allowPersonal);

  const system = context.trim().length > 0
    ? ENGINE_PREAMBLE + '\n\nCONTEXTO OPERATIVO DE CAPRI ' +
      '(autorizado por el usuario, no es un mensaje):\n' + context
    : ENGINE_PREAMBLE;

  const messages = [{ role: 'system', content: system }];

  for (const turn of request.history) {
    messages.push({
      role: turn.author === 'USER' ? 'user' : 'assistant',
      content: turn.text
    });
  }

  messages.push({ role: 'user', content: request.message });

  return messages;
}
