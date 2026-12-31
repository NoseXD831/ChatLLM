# ChatLLM

Cliente Android para conversar con proveedores externos o ejecutar modelos de texto y visión en el teléfono.

**[Descargar APK 3.4.6 de prueba · Android ARM64 · 55,1 MiB](https://raw.githubusercontent.com/NoseXD831/ChatLLM/downloads/ChatLLM-3.4.6-arm64.apk)**

[Comunidad y sugerencias](https://github.com/NoseXD831/ChatLLM/issues) · [Actualizar la galería de la web](website/capturas/README.md) · [APK de prueba anterior 3.4.5](https://raw.githubusercontent.com/NoseXD831/ChatLLM/downloads/ChatLLM-3.4.5-arm64.apk)

El APK de prueba requiere Android 8.0 o posterior. Elige el modelo dentro de ChatLLM en Configuración → Proveedores → Local.

## Conectores MCP en 3.4.6

En **Configuración → MCP → +** elige un conector o **Otro servidor** para introducir una URL. Si ya añadiste el servicio, puedes usar **Conectar** en su tarjeta. Comprueba el dominio y los permisos antes de aprobar.

- **Notion y Linear** abren la autorización del proveedor en el navegador mediante registro dinámico y PKCE S256. Tras aceptar, cierra la pestaña y vuelve a ChatLLM. Linear puede solicitar lectura y escritura.
- **GitHub** ya viene configurado. Pulsa **Copiar código y abrir GitHub**, pega el código solo en [github.com/login/device](https://github.com/login/device), revisa la solicitud y vuelve a ChatLLM tras aprobarla. En 3.4.6, si la red falla brevemente mientras esperas, ChatLLM vuelve a consultar con el mismo código. No pulses Conectar otra vez mientras esté esperando. Cuando GitHub entrega un token de renovación, ChatLLM lo usa automáticamente al conectar, sincronizar o utilizar herramientas. Si tu sesión anterior caducó, pulsa **Conectar** de nuevo.
- **Otros servidores** pueden exigir una aplicación registrada. En **Opciones de OAuth** puedes indicar el identificador de cliente público. Una cabecera Authorization manual tiene prioridad.

Espera a que la tarjeta muestre **Conectado** y el número de herramientas. Activa el servidor en los ajustes MCP de tu asistente. [Configuración, pruebas y limitaciones](docs/PLATAFORMA.md#conectores-oauth-de-346).

## Visión local y carga de modelos en 3.4.3

1. En **Configuración → Proveedores → Local**, abre Gemma 4 E2B. Si ya está instalado, conserva la descarga. Los modelos con visión muestran **Texto e imágenes** en su ficha.
2. Elige Gemma en el chat. Puedes enviar la pregunta directamente. **Cargar en memoria** es opcional.
3. Toca **+** y adjunta una imagen del teléfono de hasta 32 MiB. Puedes preguntar por una foto o una captura. Si omites la pregunta, la app pide una descripción. Vuelve a adjuntar la imagen si necesitas examinarla en otro turno.

La primera foto puede tardar más mientras se inicia el componente visual. El chat local procesa la imagen en el dispositivo y prescinde del OCR externo automático. Las herramientas de red conservan sus permisos independientes. Si Android informa de poca memoria, la app indica la RAM libre y el margen de carga. Prueba CPU y cierra otras aplicaciones si hace falta.

Las peticiones directas de hasta 1000 cifras de π se calculan localmente. «40 cifras» incluye el 3 inicial y «40 decimales» empieza a contar después del punto. ChatLLM también detecta listas que repiten la misma línea cambiando solo el índice.

## Instalación de la versión 3.4.6

El APK 3.4.1 para descarga directa incluyó el servicio de accesibilidad para controlar otras apps. Google lo identifica como uno de los posibles motivos del [bloqueo de instalaciones desde Internet](https://developers.google.com/android/play-protect/warning-dev-guidance?hl=es-419).

La descarga 3.4.6 usa el perfil de compilación `playRelease`. No incluye ese servicio, acceso a todos los archivos ni solicitud directa de excepción de batería. Usa el selector de Android para importar archivos. Esta variante tampoco comprueba actualizaciones de GitHub desde la app. Las actualizaciones de prueba se descargan desde el enlace superior.

Para actualizar, conserva la instalación anterior y mantén Play Protect activado. El APK de prueba ARM64 (código 208) conserva el identificador y certificado de los APK de prueba 3.4.4 y 3.4.5 verificados. Si Android bloquea la actualización, detente y comunica la versión del sistema y el aviso exacto en GitHub sin incluir datos privados. No desinstales la app para resolverlo.

- SHA-256 del APK de prueba 3.4.6 · `dc9798957697a50864bf41dc241e2b3552885a946eb4d5d474d07fc4387a4ee4`
- SHA-256 del APK de prueba 3.4.5 · `55faff7bb33b85929873ad6023440021870448ec625b4f6e34df9a8435071984`
- SHA-256 del APK de prueba 3.4.4 · `2b85a321ab9503a768e6d361b2d06c0de433e58d3d90e13174c95e7a4d16ea99`
- SHA-256 del APK de prueba 3.4.3 · `f3c65b7d8a8f83b40e80c94833d67fb3d98ee3443a1bd118fef353564001bc0f`
- SHA-256 del APK de prueba 3.4.2 · `0d845e6c2091eaecb5453a804bcda289895491dddd9c3e198706bf06e6c551a0`
- Validado con `python3 tools/audit/direct_apk.py ruta/al/archivo.apk` y las herramientas del SDK de Android. El control revisa el manifiesto final, la firma y la alineación. No sustituye el análisis de Play Protect ni las pruebas en el teléfono.
- Se compiló para ARM64 con la firma de prueba anterior y el sufijo de paquete `.debug`, sin depuración, sin optimización R8 ni lint de publicación y con los recursos web existentes. Es un APK de prueba distribuido por GitHub.

## Cambios de la versión 3.4.1

- **Elección de modelo.** La cabecera diferencia el modelo local del externo. Si falta el modelo fijado, vuelve a elegirlo. El selector avisa antes de pasar de local a un proveedor externo que podría recibir el historial. Los encabezados de la lista se desplazan con sus modelos.
- **Privacidad.** Cuando el modelo rápido es externo, el chat local toma el título del primer mensaje y omite las sugerencias externas. Se excluyen los chats locales de la consolidación automática de memoria en segundo plano. La búsqueda web, los servidores MCP y las herramientas remotas pueden usar Internet si se autorizan.
- **Memoria y contexto.** LiteRT busca hasta tres fragmentos relevantes en la memoria existente del asistente. Con las referencias entre chats habilitadas, puede reconocer comprobaciones previas de la terminal en ese mismo espacio. El historial se ajusta a una estimación de la ventana disponible. Las instrucciones o mensajes demasiado largos generan un aviso.
- **Agente local experimental.** Puede solicitar hasta cuatro pasos por turno con aprobación individual, consultar documentos, trabajar con la memoria y descubrir herramientas MCP. Un fallo detectado o una denegación detiene la cadena. El modelo puede no generar una llamada válida. El chat identifica los códigos 126 y 127 de la terminal.
- **Conexiones.** En MCP puedes indicar el identificador de cliente público del servidor. Para GitHub usa `https://api.githubcopilot.com/mcp/` y el ID público de tu propia aplicación OAuth con Device Flow habilitado. Se acepta la dirección oficial del recurso con o sin barra final. Nunca pegues el secreto del cliente en ese campo.
- **Compartir proveedores.** El QR y la opción de compartir envían el nombre, el tipo y la dirección base sin claves, cabeceras ni parámetros de consulta. Revisa que la ruta y el nombre no incluyan datos privados. El destinatario debe configurar sus propias credenciales.
- **Idioma.** Se ampliaron los recursos en español de Ajustes, asistentes, permisos, herramientas, memoria, archivos, multimedia y notificaciones. La revisión visual en un teléfono sigue pendiente.

## Cambios en la inferencia local

**Google LiteRT-LM 0.21.0 sustituye a Ollama y llama.cpp** como único motor local. Se retiraron sus gestores, bibliotecas nativas y controles de aceleración. La búsqueda web externa de Ollama sigue disponible como servicio independiente.

- El catálogo incluye [nueve variantes de LiteRT-LM](LITERT-LM.md) para CPU o GPU. El contexto de 4096 tokens se reparte entre las instrucciones, el historial, la pregunta, la imagen y la respuesta.
- DeepSeek R1 separa el razonamiento de la respuesta en mensajes nuevos aunque solo emita `</think>`. Usa la flecha del bloque de razonamiento para abrirlo o cerrarlo.
- Si LiteRT termina sin respuesta, ChatLLM reintenta una vez sin historial ni herramientas. Si inventa una herramienta como Clawd, puede corregir la llamada una vez con las herramientas autorizadas del paso. Desactiva el razonamiento opcional durante ese intento. El razonamiento fijo de DeepSeek se conserva. La marca de fin de texto detiene la generación de turnos ficticios.
- Los modelos locales pueden solicitar herramientas con un objeto JSON completo en la respuesta final, con o sin etiquetas de llamada. Una petición válida de `workspace_shell` usa la tarjeta de terminal habitual. El contenido de «Pensando» nunca ejecuta comandos.
- Herramientas locales experimentales con aprobación por operación. Vincula al agente un Workspace con terminal disponible y permisos de lectura, escritura y shell. Prueba con «Ejecuta pwd en la terminal». Una misma petición puede incluir una comprobación del entorno y después la operación solicitada. Cada comando requiere aprobación en su tarjeta. Si la comprobación falla o se rechaza, la secuencia termina. También se admiten operaciones de archivo y búsqueda web si están habilitadas. La búsqueda requiere conexión y envía la consulta al proveedor elegido.
- Cada modelo pendiente muestra un botón de descarga incluso con la ficha cerrada. Toca la flecha para abrir o cerrar los detalles. Abrir otra ficha cierra la anterior y conserva la descarga en curso.
- Toca el icono de descarga de cualquiera de los ocho modelos públicos para iniciar la descarga dentro de la app. WorkManager continúa la transferencia al salir de la pestaña. Puedes pausar, reanudar o descartar el archivo parcial. Android puede aplazar la descarga. Si el servidor no permite reanudar, se reiniciará desde cero. ChatLLM comprueba el tamaño y SHA-256 antes de registrar el modelo.
- Cada tarjeta usa el icono de su familia o un avatar con iniciales. Gemma 3 requiere acceso previo en Hugging Face y un token de lectura para esa descarga. También puedes importar un archivo compatible.
- El chat incorpora respuestas en streaming y cancelación. El motor conserva los pesos en memoria entre solicitudes y los libera tras 1, 2, 5 o 10 minutos de inactividad, según tu elección. El panel muestra tiempos de carga y respuesta, velocidad de generación y muestras del uso de memoria.

> **Si actualizas desde una versión anterior**, revisa el modelo seleccionado antes de enviar mensajes en chats antiguos. Si se eliminó el modelo fijado, selecciona otro para seguir.

## Cómo añadir un modelo propio

En **Configuración → Proveedores → Local**, elige CPU o GPU y toca **Importar modelo .litertlm**. Selecciona un archivo de confianza desde el almacenamiento del teléfono. ChatLLM hace una copia privada, libera el modelo activo y prueba una generación breve antes de registrar el nuevo archivo. Si la prueba falla con GPU, puedes volver a intentarlo con CPU.

Los modelos propios aparecen al principio de la lista. Los archivos idénticos se reconocen aunque tengan otro nombre. Eliminar una copia local conserva el archivo original. LiteRT-LM comprueba las modalidades del archivo instalado. Cambiar la extensión de un GGUF no lo convierte en un modelo compatible.

## Cómo probar el modelo local

1. Abre **Configuración → Proveedores → Local**.
2. Elige CPU o GPU. Toca el botón de descarga de Qwen3-0.6B INT4 o importa el archivo compatible de 328 MiB.
3. Pulsa **Cargar en memoria** y selecciona **Qwen3-0.6B · INT4 · LiteRT-LM** en el chat.
4. Usa la bombilla para elegir el nivel de razonamiento en Qwen3 de 0,6B o 1,7B y MiniCPM5.

La CPU está seleccionada de forma predeterminada. En la ficha de un modelo instalado puedes comparar CPU y GPU con la misma petición breve. La primera ejecución calienta el motor y la media de las dos siguientes decide qué opción usar. Si la inicialización en GPU devuelve un error recuperable se intenta con CPU. Un fallo nativo del controlador aún puede cerrar la aplicación. Qwen3-4B Thinking y Gemma 4 E2B pueden agotar la memoria de dispositivos con 8 GB de RAM.

## Verificación de 3.4.1

- De 948 casos en los módulos app, ai y oauth, 943 pasaron en la primera ejecución y 5 se omitieron. Dos de los omitidos pasaron después contra el ejemplo oficial simple-auth del SDK Python MCP 1.29.0 en localhost. Se comprobó la llamada MCP `initialize` tras el intercambio de código con PKCE S256 y el rechazo del verificador incorrecto. No se usó una cuenta de GitHub.
- Quedaron sin ejecutar tres casos que necesitan recursos externos al conjunto de pruebas básico. Son la búsqueda con el laboratorio SearXNG, una inferencia con pesos locales y la importación de un archivo de DeepSeek.
- Se compiló un APK de prueba ARM64 con versión 203, firma de prueba, sufijo de paquete `.debug` y depuración deshabilitada. Para esta comprobación se reutilizaron los recursos web, se desactivaron la optimización R8 y el control de lint de publicación y se limitó el empaquetado a ARM64. La configuración normal de publicación conserva sus optimizaciones. El compilador avisó de entradas del perfil de arranque no encontradas.
- El APK pasó la comprobación de firma v2 y la alineación a 16 KiB. Coinciden el identificador de paquete y el certificado del APK de prueba 3.4.0 examinado. SHA-256 del archivo de prueba 3.4.1 `01fa9995a4ae8fe199bb431ff366f43c9d67ee239feaae3ef446e08b9cd61d87`.
- Falta validación en Android de la instalación, las pantallas, las descargas en segundo plano, el rendimiento de inferencia y la autorización con una cuenta real.

## Verificación de la entrega anterior

Pasaron las pruebas seleccionadas del agente, LiteRT, Workspace y migración. Se verificaron la firma del APK ARM64, la alineación a 16 KiB y la inclusión de la biblioteca GPU. Quedan pendientes la prueba en Android de la importación de un modelo externo real, la inferencia con cada variante, la cancelación y la comparación de rendimiento en un teléfono físico.

**SHA-256 del APK ARM64 anterior** `f38bb16c6c0ddb23f11fc8f1570c137bcae058ba3178a6f482499ff453ca47bf`

## Terminal de Ubuntu

El agente local ejecuta comandos sin entrada interactiva. Antes de mostrar la tarjeta de aprobación, ChatLLM añade `-y --no-remove` y `DEBIAN_FRONTEND=noninteractive` a instalaciones por nombre y actualizaciones sencillas de APT en PRoot. Se admite un `apt update` o `apt-get update` previo unido con `&&`. Si APT necesita eliminar paquetes, la operación se detiene. Se conservan las comprobaciones de autenticidad. Los scripts, SSH, las eliminaciones y otros programas conservan sus propios requisitos de confirmación.


El Workspace local con PRoot usa una identidad root simulada dentro de Ubuntu. No concede acceso root a Android. Si aparece el código 127, comprueba qué programa falta con `command -v`. Para revisar paquetes sin instalarlos, usa `apt-get -s upgrade`. Revisa siempre los comandos antes de aprobarlos.

## Créditos y licencia

ChatLLM es una modificación de [RikkaHub 3.4.0](https://github.com/rikkahub/rikkahub). Damos las gracias a sus autores y colaboradores por el cliente Android original, la interfaz de chat, los proveedores y las herramientas de Workspace.

ChatLLM se distribuye bajo la [GNU Affero General Public License v3.0](LICENSE). Se conservan los avisos de autoría y las licencias de los componentes originales. El [código fuente de ChatLLM](https://github.com/NoseXD831/ChatLLM) y el [historial de modificaciones](https://github.com/NoseXD831/ChatLLM/commits/main/) están disponibles en GitHub.

[Informe de integración](docs/CHATLLM.md) · [Motor local](LITERT-LM.md)
