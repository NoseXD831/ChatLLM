# ChatLLM

Cliente Android para conversar con proveedores externos o ejecutar un modelo de texto en el teléfono.

**[Descargar APK de prueba para Android ARM64 · CPU y GPU · 73 MiB](https://raw.githubusercontent.com/NoseXD831/ChatLLM/downloads/ChatLLM-Apt-arm64.apk)**

El APK de depuración requiere Android 8.0 o posterior. Elige el modelo dentro de ChatLLM en Configuración → Proveedores → Local.

## Cambios en la inferencia local

**Google LiteRT-LM 0.21.0 sustituye a Ollama y llama.cpp** como único motor local. Se retiraron sus gestores, bibliotecas nativas y controles de aceleración. La búsqueda web externa de Ollama sigue disponible como servicio independiente.

- El catálogo incluye [nueve variantes de texto](LITERT-LM.md) para CPU o GPU, con una ventana de 4096 tokens entre entrada y respuesta. Esta versión local no admite imágenes ni aceleración por NPU.
- DeepSeek R1 separa el razonamiento de la respuesta en mensajes nuevos aunque solo emita `</think>`. Usa la flecha del bloque de razonamiento para abrirlo o cerrarlo.
- Si LiteRT termina sin respuesta, ChatLLM reintenta una vez sin historial ni herramientas. Si inventa una herramienta como Clawd, puede corregir la llamada una vez con las herramientas autorizadas del paso. Desactiva el razonamiento opcional durante ese intento. El razonamiento fijo de DeepSeek se conserva. La marca de fin de texto detiene la generación de turnos ficticios.
- Los modelos locales pueden solicitar herramientas con un objeto JSON completo en la respuesta final, con o sin etiquetas de llamada. Una petición válida de `workspace_shell` usa la tarjeta de terminal habitual. El contenido de «Pensando» nunca ejecuta comandos.
- Herramientas locales experimentales con aprobación por operación. Vincula al agente un Workspace con terminal disponible y permisos de lectura, escritura y shell. Prueba con «Ejecuta pwd en la terminal». Una misma petición puede incluir una comprobación del entorno y después la operación solicitada. Cada comando requiere aprobación en su tarjeta. Si la comprobación falla o se rechaza, la secuencia termina. También se admiten operaciones de archivo y búsqueda web si están habilitadas. La búsqueda requiere conexión y envía la consulta al proveedor elegido.
- Cada modelo pendiente muestra un botón de descarga incluso con la ficha cerrada. Toca la flecha para abrir o cerrar los detalles. Abrir otra ficha cierra la anterior y conserva la descarga en curso.
- Toca el icono de descarga de cualquiera de los ocho modelos públicos para iniciar la descarga dentro de la app. Mantén abierta la pestaña Local. Puedes cancelar desde la tarjeta. ChatLLM comprueba el tamaño y SHA-256 antes de registrar el modelo.
- Cada tarjeta usa el icono de su familia o un avatar con iniciales. Gemma 3 requiere acceso previo en Hugging Face y un token de lectura para esa descarga. También puedes importar un archivo compatible.
- El chat incorpora respuestas en streaming y cancelación. El motor conserva los pesos en memoria entre solicitudes y los libera tras dos minutos de inactividad. El panel muestra tiempos de carga y respuesta, velocidad de generación y muestras del uso de memoria.

> **Si actualizas desde una versión anterior**, revisa el modelo seleccionado antes de enviar mensajes en chats antiguos. Si el modelo anterior ya no existe, el asistente puede usar su modelo predeterminado, incluido un proveedor en la nube.

## Cómo añadir un modelo propio

En **Configuración → Proveedores → Local**, elige CPU o GPU y toca **Importar modelo .litertlm**. Selecciona un archivo de confianza desde el almacenamiento del teléfono. ChatLLM hace una copia privada, libera el modelo activo y prueba una generación breve antes de registrar el nuevo archivo. Si la prueba falla con GPU, puedes volver a intentarlo con CPU.

Los modelos propios aparecen al principio de la lista. Los archivos idénticos se reconocen aunque tengan otro nombre. Eliminar una copia local conserva el archivo original. La importación admite chat de texto con LiteRT-LM. Cambiar la extensión de un GGUF no lo convierte en un modelo compatible.

## Cómo probar el modelo local

1. Abre **Configuración → Proveedores → Local**.
2. Elige CPU o GPU. Toca el botón de descarga de Qwen3-0.6B INT4 o importa el archivo compatible de 328 MiB.
3. Pulsa **Cargar en memoria** y selecciona **Qwen3-0.6B · INT4 · LiteRT-LM** en el chat.
4. Usa la bombilla para elegir el nivel de razonamiento en Qwen3 de 0,6B o 1,7B y MiniCPM5.

La CPU está seleccionada de forma predeterminada. Si el controlador de tu teléfono falla al cargar el modelo en GPU, vuelve a CPU. Qwen3-4B Thinking y Gemma 4 E2B pueden agotar la memoria de dispositivos con 8 GB de RAM.

## Verificación de esta versión

Pasaron las pruebas seleccionadas del agente, LiteRT, Workspace y migración. Se verificaron la firma del APK ARM64, la alineación a 16 KiB y la inclusión de la biblioteca GPU. Quedan pendientes la prueba en Android de la importación de un modelo externo real, la inferencia con cada variante, la cancelación y la comparación de rendimiento en un teléfono físico.

**SHA-256 del APK ARM64** `f38bb16c6c0ddb23f11fc8f1570c137bcae058ba3178a6f482499ff453ca47bf`

## Terminal de Ubuntu

El agente local ejecuta comandos sin entrada interactiva. Antes de mostrar la tarjeta de aprobación, ChatLLM añade `-y --no-remove` y `DEBIAN_FRONTEND=noninteractive` a instalaciones por nombre y actualizaciones sencillas de APT en PRoot. Se admite un `apt update` o `apt-get update` previo unido con `&&`. Si APT necesita eliminar paquetes, la operación se detiene. Se conservan las comprobaciones de autenticidad. Los scripts, SSH, las eliminaciones y otros programas conservan sus propios requisitos de confirmación.


El Workspace local con PRoot usa una identidad root simulada dentro de Ubuntu. No concede acceso root a Android. Si aparece el código 127, comprueba qué programa falta con `command -v`. Para revisar paquetes sin instalarlos, usa `apt-get -s upgrade`. Revisa siempre los comandos antes de aprobarlos.

## Créditos y licencia

ChatLLM es una modificación de [RikkaHub 3.4.0](https://github.com/rikkahub/rikkahub). Damos las gracias a sus autores y colaboradores por el cliente Android original, la interfaz de chat, los proveedores y las herramientas de Workspace.

ChatLLM se distribuye bajo la [GNU Affero General Public License v3.0](LICENSE). Se conservan los avisos de autoría y las licencias de los componentes originales. El [código fuente de ChatLLM](https://github.com/NoseXD831/ChatLLM) y el [historial de modificaciones](https://github.com/NoseXD831/ChatLLM/commits/main/) están disponibles en GitHub.

[Informe de integración](docs/CHATLLM.md) · [Motor local](LITERT-LM.md)
