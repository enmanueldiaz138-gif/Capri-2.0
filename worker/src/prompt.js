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

// Cabeceras de sección que la app puede incluir en `context`
// (formato de core/CapriCore.kt → buildAssistantContext).
//
// PERSONALES: se excluyen por completo (con todas sus líneas de
// continuación) cuando ALLOW_PERSONAL_CONTEXT=false.
export const PERSONAL_SECTION_PREFIXES = [
  'INTERESES ACTIVOS:',
  'EXPERIENCIAS CONFIRMADAS:',
  'APRENDIZAJES DEL USUARIO'
];

// SEGURAS: identidad y configuración propia de Capri (no son
// datos personales del usuario): se envían siempre.
export const SAFE_SECTION_PREFIXES = [
  'IDENTIDAD:',
  'PRINCIPIOS PROTEGIDOS:',
  'RASGOS:',
  'ESTILO:',
  'REGLA DE PERSONALIDAD:',
  'INTENCIÓN DETECTADA:',
  'EXPRESIÓN VISUAL:',
  'LÍMITES:'
];

const KNOWN_SECTION_PREFIXES = [
  ...PERSONAL_SECTION_PREFIXES,
  ...SAFE_SECTION_PREFIXES
];

// Caracteres invisibles/de formato que pueden camuflar cabeceras
// (ZWSP U+200B, ZWNJ, ZWJ, marcas bidi, word joiner, BOM, soft
// hyphen…). Se eliminan ANTES de clasificar para que ninguna
// cabecera pueda ocultarse con ellos.
const INVISIBLE_CHARS = /[\p{Cf}\u200B-\u200D]/gu;

// Separadores de línea admitidos: LF (\n), CRLF (\r\n) y CR puro
// (\r). Un CR puro no puede colapsar el parseo para dejar
// sobrevivir contenido personal.
const LINE_SEPARATORS = /\r\n|[\n\r]/;

/**
 * Filtra las secciones personales del contexto.
 *
 * Regla A2-1: al encontrar la PRIMERA cabecera personal se
 * descarta esa sección y ABSOLUTAMENTE TODO el contenido
 * posterior, sin excepción. El modo seguro nunca se reactiva
 * después de una sección personal: el contenido controlado por el
 * usuario (que llega a las secciones personales con saltos de
 * línea) no puede introducir cabeceras falsas para alterar la
 * clasificación y sacar datos por detrás. Como en
 * buildAssistantContext las secciones personales se escriben al
 * FINAL, todas las seguras anteriores se conservan completas.
 *
 * Endurecimiento: los caracteres invisibles (ZWSP y afines) se
 * eliminan antes de clasificar, para que ninguna cabecera pueda
 * ocultarse con ellos, y los separadores LF, CRLF y CR puro se
 * reconocen como fin de línea. La salida se normaliza a '\n'.
 *
 * Política FAIL-CLOSED: el contenido que no pertenece a ninguna
 * sección conocida (texto libre antes de la primera cabecera o
 * fuera de las listas) también se elimina, para que ninguna
 * información sin clasificar pueda viajar sin consentimiento.
 * Si la app añade secciones nuevas, deben registrarse aquí (y
 * clasificarse como personales o seguras) antes de viajar.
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

  // 'unknown' = delante de la primera cabecera conocida (se
  // descarta); 'safe' = dentro de una sección segura (se conserva,
  // incluidas sus líneas de continuación).
  let mode = 'unknown';

  const kept = [];

  // Normalización previa: fuera los caracteres invisibles (ninguna
  // cabecera puede camuflarse con ZWSP y afines) y separación por
  // LF, CRLF o CR puro. El corte A2-1 actúa después, igual.
  const normalized = context.replace(INVISIBLE_CHARS, '');

  for (const line of normalized.split(LINE_SEPARATORS)) {

    const trimmed = line.trimStart();

    // A2-1: corte total desde la primera cabecera personal.
    if (PERSONAL_SECTION_PREFIXES.some(
      (prefix) => trimmed.startsWith(prefix)
    )) {
      break;
    }

    if (KNOWN_SECTION_PREFIXES.some(
      (prefix) => trimmed.startsWith(prefix)
    )) {
      mode = 'safe';
    }

    if (mode === 'safe') {
      kept.push(line);
    }
  }

  return kept.join('\n');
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
