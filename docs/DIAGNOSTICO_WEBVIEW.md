# Diagnóstico de WebView: mensajes y escaneo

## Resultado en el dispositivo

Se probó en la tablet Xiaomi 21051182G (`nabu_global`), Android 13 / API 33, con Android System WebView `157.0.8103.50`. El viewport WebView medido fue `800 × 1038` CSS px, DPR 2. La aplicación regresó a `/messages` con el User-Agent de Windows / Chrome 120 solicitado por el proyecto después de instalar y reiniciar; no fue necesario volver a autenticarse. Se usó solo el chat de prueba acordado.

Antes del ajuste del panel, el rail medía 72 px, la columna de chats 320 px y el área de conversación 408 px. TikTok tiene dos scrollers internos: la lista medía `scrollHeight=1524/clientHeight=982` y el historial llegó a `scrollHeight=5032/clientHeight=896`. Gestos sobre la lista movieron `scrollTop` de 0 a 542; gestos sobre el historial lo movieron de 2720 a 3409. Esto confirma scroll real en ambos contenedores. Se llegó a una fila fuera del primer viewport, pero no se abrió otro chat para respetar el límite del conjunto de prueba.

La adaptación de `/messages` reconoce la jerarquía medida y restaura estilos al salir o si deja de coincidir. Reduce el drawer a 251 px y hace crecer el layout del chat bajo la columna superpuesta; el WebView reporta el chat en 728 px de ancho, con aproximadamente 477 px libres a la derecha del drawer. Conserva las posiciones de los scrollers internos. El cambio es proporcional y admite viewports desde ~340 CSS px; no altera UA, login ni la navegación.

## Causa y correcciones del escáner

En el chat autorizado, el detector encontró candidatos HTTPS con `alt="sticker"`, clase de sticker, `currentSrc` disponible y sin marcadores de avatar, perfil, emoji o reacción. Los ocho primeros candidatos compartían el host `p16-tiktok-dm-sticker-sign-sg.ibyteimg.com`; la lista duplicada de dominios de Kotlin no lo aceptaba, por eso terminaban como URLs rechazadas. La política compartida conserva los cinco sufijos ya permitidos y agrega únicamente ese host exacto observado. No se abrió el permiso a todo `ibyteimg.com`.

La captura visible de la primera pasada dio ocho candidatos; el desplazamiento por el mismo chat reveló uno adicional. Se descargaron y guardaron nueve stickers: cinco fijos y cuatro animados. La biblioteca mostró las nueve miniaturas locales. Tras volver a escanear, el guardado dio `0 nuevos · 9 duplicados · 0 errores`. En la última build instalada, Resultados también mostró la miniatura remota correctamente y un nuevo guardado dio `0 nuevos · 1 duplicado · 0 errores`.

El cargador de miniaturas de Resultados tenía otra lista de CDN, que no incluía el host medido, y un perfil HTTP distinto. Ahora reutiliza la misma política Kotlin para la URL inicial y redirect, mantiene los límites de bytes/dimensiones/píxeles/concurrencia y usa el mismo User-Agent de escritorio. El descargador de archivos originales mantenía User-Agent móvil y WebP estricto; no se modificaron porque las nueve descargas reales se guardaron correctamente como WebP. Los comentarios no se excluyeron indiscriminadamente: las imágenes reales marcadas como sticker no coincidían con esas exclusiones.

El detector sigue limitado a 300 candidatos por pasada y a imágenes marcadas visibles en el DOM. La extracción histórica requiere desplazamiento manual; no implica recorrido de mensajes no renderizados.

## Sesión, datos y comentarios

El paquete ya estaba instalado cuando se hicieron las últimas actualizaciones. Cada build usó `adb install -r`, el mismo `applicationId`, `versionCode=1` y certificado debug SHA-256 `bdb4fbd41a93a4828429b839e8869570704b38f3a42c7744a3eca2771430c294`. No se ejecutaron `uninstall`, `pm clear`, limpieza de cookies ni eliminación de datos. Después de detener y relanzar la app, `/messages` siguió autenticado y la Biblioteca mantuvo nueve stickers y sus imágenes.

Los comentarios no se pudieron validar. Para buscar una publicación pública de prueba, TikTok presentó un CAPTCHA antes de mostrar un resultado; no se interactuó con él ni se intentó eludirlo. Se usó el botón nativo **Mensajes** para regresar a `/messages`, conservando el User-Agent y la sesión. El chat acordado tampoco contiene un panel de comentarios. No se afirma que la web de comentarios carezca de soporte; el flujo queda pendiente hasta poder acceder sin resolver un desafío.

No se enviaron mensajes, stickers ni reacciones, no se abrieron otros chats y no se registraron nombres, texto de mensajes, URLs firmadas, credenciales ni cookies. Las capturas temporales de diagnóstico se eliminaron al cerrar la validación.
