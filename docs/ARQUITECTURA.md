# Arquitectura local

## Importador

`MainActivity` reserva espacio para la barra, el WebView, las acciones y la navegación. El escaneo manual evalúa `detect_stickers.js` en la página abierta y recibe candidatos por el callback de `evaluateJavascript`; no expone un puente JavaScript nativo. El importador acumula candidatos con URL HTTPS de dominios CDN de TikTok y conserva la selección al recibir nuevos resultados. No abre chats ni recorre el historial automáticamente.

## Biblioteca

`StickerLibraryRepository` guarda el catálogo en Room y los WebP privados en `filesDir/sticker-library/originals`. Importa archivos con escritura temporal, hash SHA-256 y deduplicación por bytes. Los originales de TikTok y archivos se copian sin recomprimir; las versiones para WhatsApp se generan al crear un paquete. El respaldo automático de Android está desactivado para no incluir datos web.

## Preparación y exportación

`LibraryPackBuilder` vuelve a procesar cada original a un lienzo WebP de 512 × 512, valida el límite de tamaño y usa `PackPlanner` para dividir selecciones sin omitir elementos. Los grupos de 1–2 elementos permanecen seleccionados como borrador temporal; WhatsApp requiere al menos 3 por paquete y permite hasta 30.

Un paquete que contiene animación se exporta como animado. Para cada fijo, `WebpStillMuxer` conserva el bitstream VP8/VP8L y crea dos cuadros WebP con la misma imagen. Rechaza estructuras que no reconoce y comprueba el contenedor y sus cuadros antes de guardarlo. La aceptación de este contenedor por WhatsApp y su apariencia real siguen pendientes de prueba en dispositivo.

## Proveedor de WhatsApp

`StickerContentProvider` publica hasta diez paquetes expuestos, verifica identificadores y nombres de archivos contra el paquete almacenado, exige lectura y resuelve el archivo canónico dentro del directorio privado. En Paquetes se puede elegir cuáles exponer. `PackEditorActivity` edita nombre y orden, conserva los nombres de archivo y aumenta `imageDataVersion`. Los metadatos de paquetes continúan en archivos JSON atómicos para mantener compatibilidad con paquetes existentes; el catálogo de stickers vive separado en Room.

`SettingsActivity` muestra una estimación de almacenamiento, permite limpiar caché de WebView sin tocar originales, ofrece borrar cookies/datos web con confirmación y crea/restaura respaldos ZIP mediante Storage Access Framework. El gestor valida rutas, límites, hashes y tipos de activos antes de aplicar una restauración; conserva los paquetes locales que no estén en el archivo y rechaza exceder diez paquetes expuestos. También muestra la versión de Android System WebView.

## Límites actuales

- La observación DOM continua y el escaneo progresivo del historial no están implementados; el usuario escanea manualmente lo que TikTok ya cargó.
- La edición de portada aún está pendiente.
- La lista de paquetes permite abrir WhatsApp, pero no puede confirmar de forma fiable si el usuario completó la incorporación.
- El mux de WebP se valida estructuralmente en código; falta decodificar e importar el resultado real en Messenger y Business.
