#!/usr/bin/env bash
# Valida el AAB internalRelease de CAPRI (Etapa 9.8B) SIN claves:
# paquete, etiqueta, versión, SDK, endpoint Dev y ausencia de
# credenciales. Determinista: sin red ni estado externo.
#
# Uso:
#   validar-aab-internal.sh <app.aab> <versionCode> <versionName> [endpoint-dev-esperado]
#
#   Sin endpoint esperado: el bundle NO debe contener ninguna URL de
#   workers.dev (conexión desactivada). Con endpoint esperado: debe
#   contener exactamente esa URL del entorno Dev y ninguna otra.
#
# Variables:
#   BUNDLETOOL_JAR  ruta al jar de bundletool (por defecto
#                   /tmp/bundletool.jar).
set -euo pipefail

AAB="${1:?Uso: validar-aab-internal.sh <app.aab> <versionCode> <versionName> [endpoint-dev-esperado]}"
VERSION_CODE="${2:?Falta el versionCode esperado}"
VERSION_NAME="${3:?Falta el versionName esperado}"
ENDPOINT_ESPERADO="${4:-}"
BUNDLETOOL_JAR="${BUNDLETOOL_JAR:-/tmp/bundletool.jar}"
bt() { java -jar "$BUNDLETOOL_JAR" "$@"; }

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

echo "== 1. Estructura del bundle =="
bt validate --bundle="$AAB"
echo "OK bundle válido"

echo "== 2. Manifiesto: paquete, versión, SDK =="
bt dump manifest --bundle="$AAB" > "$TMP/manifest.xml"
grep -F 'package="com.capri.assistant"' "$TMP/manifest.xml" > /dev/null
echo "OK paquete com.capri.assistant"
grep -F "android:versionCode=\"$VERSION_CODE\"" "$TMP/manifest.xml" > /dev/null
echo "OK versionCode $VERSION_CODE"
grep -F "android:versionName=\"$VERSION_NAME\"" "$TMP/manifest.xml" > /dev/null
echo "OK versionName $VERSION_NAME"
grep -F 'android:minSdkVersion="31"' "$TMP/manifest.xml" > /dev/null
echo "OK minSdk 31"
grep -F 'android:targetSdkVersion="36"' "$TMP/manifest.xml" > /dev/null
echo "OK targetSdk 36"

echo "== 3. Etiqueta y ausencia de credenciales =="
unzip -oq "$AAB" -d "$TMP/aab"
grep -raF "CAPRI Test Interno" "$TMP/aab" > /dev/null
echo "OK etiqueta 'CAPRI Test Interno'"
# Prohibidos: nombre del Worker de producción, material criptográfico
# y patrones de credenciales conocidos.
if grep -raE -- "capri-grok-bridge-prod|-----BEGIN|google-services|AIza[0-9A-Za-z_-]{10,}|sk-[A-Za-z0-9]{16,}|xai-[A-Za-z0-9]{16,}" "$TMP/aab" > /dev/null; then
  echo "ERROR: contenido prohibido (producción o credenciales) en el bundle"
  exit 1
fi
echo "OK sin credenciales ni referencias a producción"

echo "== 4. Endpoint Dev =="
# Solo URLs completas https://…workers.dev (el literal de la regex
# interna no contiene 'https://', por lo que no interfiere).
URLS="$(grep -rhoEa "https://[A-Za-z0-9._-]+\.workers\.dev" "$TMP/aab" | sort -u || true)"
if [ -n "$ENDPOINT_ESPERADO" ]; then
  echo "$URLS" | grep -Fx "$ENDPOINT_ESPERADO" > /dev/null
  NUM="$(echo "$URLS" | grep -c . || true)"
  if [ "$NUM" -ne 1 ]; then
    echo "ERROR: endpoints inesperados en el bundle:"
    echo "$URLS"
    exit 1
  fi
  echo "OK únicamente el endpoint Dev esperado"
else
  if [ -n "$URLS" ]; then
    echo "ERROR: endpoints presentes sin configuración:"
    echo "$URLS"
    exit 1
  fi
  echo "OK sin endpoints (conexión desactivada)"
fi

echo "== VALIDACIÓN AAB OK =="
