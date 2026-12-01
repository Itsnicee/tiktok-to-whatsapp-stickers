# Validación local y en tablet

## Build entregable

- Compilación y pruebas JUnit: `:app:testDebugUnitTest assembleDebug` — correctas.
- Pruebas JavaScript del detector: `node --test app/src/test/js/detect_stickers.test.cjs` — 4 aprobadas, 0 fallos.
- Variante: Debug, `applicationId=com.thenicebott.tiktokstickers`, `versionName=1.0`, `versionCode=1`.
- APK: `app/build/outputs/apk/debug/app-debug.apk`.
- SHA-256 (build final con rediseño UI/UX): `d384d55324be01c5b3bb73333940a2ed49e170d31fa3696aca3b5cdac8a75006`.
- Certificado debug SHA-256: `bdb4fbd41a93a4828429b839e8869570704b38f3a42c7744a3eca2771430c294`.
- Se comparó la firma instalada con la nueva APK y ambas coinciden. Actualización aplicada con `adb install -r`; no se borraron datos.

## Tablet y sesión

- Dispositivo: Xiaomi `21051182G` / `nabu_global`, Android 13 (API 33).
- Android System WebView: `157.0.8103.50`.
- El User-Agent efectivo fue Windows 10 / Chrome 120 antes y después de las actualizaciones. La página cargada fue `/messages`.
- La sesión de TikTok siguió disponible tras `adb install -r` y después de detener y relanzar la aplicación.

## Flujos verificados

- La lista de chats y el historial usan scrolls DOM internos. Gestos de tablet cambiaron sus posiciones; el historial se recorrió de `scrollTop=2720` a `3409` y la lista de `0` a `542`.
- En Resultados se encontró y descargó una miniatura visible; ya no queda negra.
- En el chat de prueba se acumularon nueve stickers: cinco fijos y cuatro animados. Los nueve aparecen con miniaturas en Biblioteca.
- Al guardar la colección de nueve por segunda vez: `0 nuevos · 9 duplicados · 0 errores`. Después de la última actualización/reinicio, Biblioteca conservó los nueve y un guardado adicional dio `0 nuevos · 1 duplicado · 0 errores`.
- No se abrió ninguna conversación fuera del chat acordado. Se alcanzaron filas fuera del primer viewport al desplazar la lista, pero no se abrió otra conversación.
- Los comentarios de una publicación independiente quedaron pendientes: al buscar un video público de prueba, TikTok presentó un CAPTCHA. No se resolvió ni eludió; se volvió a `/messages` con el botón nativo y la sesión siguió disponible.

## Alcance y límites

Cada escaneo procesa como máximo 300 candidatos visibles. Para descubrir stickers más antiguos, el usuario debe desplazar el historial y volver a escanear. No se verificó la captura desde comentarios. No se enviaron mensajes, stickers ni reacciones.
