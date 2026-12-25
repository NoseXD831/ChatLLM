# ChatLLM · LiteRT-LM en evaluación

En Configuración → Proveedores → Local, la tarjeta de Qwen3 permite descargar explícitamente desde Hugging Face o importar con el selector de Android. Elige después Qwen3-0.6B · INT4 · LiteRT-LM en el selector del chat. «Cargar en memoria» precarga el modelo, sin cambiar conversaciones. «Eliminar copia local» conserva el archivo original externo. La aplicación no convierte GGUF.

## Arquitectura y alcance

- Android minSdk 26, target 37. El AAR de LiteRT-LM 0.21.0 y los AAR de LiteRT 2.5.0 declaran minSdk 24 y distribuyen arm64-v8a y x86_64. La preferencia persistente selecciona Backend.CPU() o Backend.GPU(). Cambiar de modelo o procesador libera el motor anterior y separa las cachés de compilación. No se añade QNN. LiteRT-LM es el único motor local. Se conservan los avisos legales históricos.
- ProviderManager enruta el UUID reservado a LiteProvider. Reutiliza el registro serializable existente de modelos, ChatRequestFactory y StreamChunkHandler. Los proveedores externos y su transporte permanecen separados. La normalización de preferencias descarta solo los dos UUID internos retirados. La búsqueda web externa sigue disponible.
- Las descargas de catálogo usan el tamaño y el SHA-256 publicados. El importador externo comprueba la [cabecera LITERTLM](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.21.0/schema/core/litertlm_header.h) y calcula el SHA-256 para identificar duplicados. El hash de un archivo externo no certifica su procedencia.
- Cada importación nueva pasa por una copia temporal y una conversación de prueba con el texto «Hello», sin datos del usuario, con un máximo de cuatro tokens y el procesador elegido. Solo se añade al selector si devuelve contenido o un canal con texto. Una plantilla incompatible o un límite de contexto inferior al configurado puede impedir la importación. Una prueba breve no garantiza estabilidad ni calidad del modelo.
- Los modelos externos usan un identificador basado en el contenido y un registro privado en noBackupFilesDir. Los archivos idénticos a entradas del catálogo reutilizan su configuración. Para archivos desconocidos no se presuponen modos de razonamiento ni visión.
- LiteRuntime serializa el acceso al motor y libera los pesos con presión de memoria, manualmente y tras el intervalo de inactividad elegido (dos minutos por defecto). Reutiliza Engine y su directorio de caché. Crea una Conversation por solicitud con instrucciones e historial textual por roles. Esto permite regenerar y cambiar de rama sin compartir KV entre chats. No hay reutilización incremental de KV entre turnos. El límite de 4096 incluye entrada y salida. Se reserva espacio para la salida y la plantilla y se seleccionan pares de mensajes recientes y pertinentes. El cálculo por caracteres es aproximado y no sustituye al tokenizador del modelo.
- sendMessageStream alimenta el flujo normal de texto. El cierre anticipado solicita cancelProcess y se cierra la conversación. La inicialización nativa puede terminar antes de atender una cancelación. El adaptador admite texto y, en modelos compatibles, una imagen. Queda pendiente la paridad de parámetros de muestreo.

## Imágenes y memoria en 3.4.3

La [ficha de Gemma 4 E2B](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) documenta el mapeo de pesos y la carga del componente visual bajo demanda. Para los archivos instalados, incluidos los importados, ChatLLM consulta `ModelInfo.inputModalities()`, los backends de visión y el presupuesto visual de LiteRT-LM. El resultado se guarda en memoria por SHA-256. Si la consulta falla, solo el archivo verificado de Gemma 4 tiene visión preconfigurada. La detección de capacidades no prueba que el dispositivo tenga RAM o un controlador compatible.

El primer envío con imagen cambia el motor de texto por uno con `visionBackend` y caché propia. El motor visual puede seguir recibiendo texto. Solo se acepta una imagen del último mensaje desde la carpeta privada de adjuntos. Se limita el tamaño de archivo a 32 MiB y las dimensiones originales a 128 megapíxeles. Se reduce la imagen antes de enviar `Content.ImageBytes` junto a `Content.Text` en la misma conversación. No se guardan copias JPEG adicionales en disco. Un modelo sin visión devuelve un aviso si recibe una imagen. El historial se mantiene en texto.

En CPU, el umbral preventivo de Gemma 4 reserva 1536 MiB más el mayor entre 512 MiB y el umbral de Android. Al cargar visión añade 512 MiB. Son criterios de admisión, no mediciones de consumo. Si hay presión de memoria, se vuelve a consultar dos veces antes de rechazar la carga. Pasar la app a segundo plano por sí solo ya no se interpreta como un aviso de RAM baja.

## Catálogo experimental

Cada enlace apunta a la revisión fijada en LiteWeights. El tamaño corresponde al archivo en disco. La RAM necesaria depende del dispositivo, del controlador y del contexto.

| Modelo | Descarga | Razonamiento en ChatLLM |
|---|---:|---|
| [Qwen3-0.6B · INT4](https://huggingface.co/litert-community/Qwen3-0.6B/blob/8d42ab5f1db14cad987fac57aeb17d070f9e180d/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm) | 327 MiB | Opcional |
| [Qwen3-1.7B · INT4](https://huggingface.co/litert-community/Qwen3-1.7B/blob/3e71fdc616e563401dead2e0992fbf39c79390f6/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm) | 931 MiB | Opcional |
| [Qwen3-1.7B · INT8](https://huggingface.co/litert-community/Qwen3-1.7B/blob/3e71fdc616e563401dead2e0992fbf39c79390f6/Qwen3_1.7B.litertlm) | 1673 MiB | Opcional |
| [Gemma 3 1B · INT4](https://huggingface.co/litert-community/Gemma3-1B-IT/blob/a9bd85643f05cdb1e5cd5af7ba4e74b0e8210ca0/Gemma3-1B-IT_multi-prefill-seq_q4_ekv4096.litertlm) | 557 MiB | Sin interruptor |
| [MiniCPM5-1B · INT4/8](https://huggingface.co/litert-community/MiniCPM5-1B/blob/4f39a7a6864dd0cc1ed9361b4ae51e7acd46d86c/minicpm_wi4b32_wi8_afp32.litertlm) | 755 MiB | Opcional |
| [Qwen2.5-1.5B Instruct · INT8](https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/blob/60257f9f1d00ca1f24cc5ce3b829b4139be1ca2b/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm) | 1523 MiB | Sin interruptor |
| [DeepSeek R1 Distill Qwen 1.5B · INT8](https://huggingface.co/litert-community/DeepSeek-R1-Distill-Qwen-1.5B/blob/1e4af2ff557cbb7b7ff12ff4b0a7a1fac1f126a5/DeepSeek-R1-Distill-Qwen-1.5B_multi-prefill-seq_q8_ekv4096.litertlm) | 1748 MiB | Fijo |
| [Qwen3-4B Thinking · INT4](https://huggingface.co/litert-community/Qwen3-4B-Thinking-2507/blob/ac65bc03b1ad96f1a79bf5be013f4ab97b01ba44/Qwen3_4b_thinking_dynamic_wi4b32_afp32.litertlm) | 2168 MiB | Fijo |
| [Gemma 4 E2B](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/blob/c6a1202a829ddd234650c1adaebfa7215c935c8b/gemma-4-E2B-it.litertlm) | 2366 MiB | Sin interruptor |

- La bombilla abre el selector de niveles en modelos con razonamiento opcional. Apagado desactiva el razonamiento y automático deja el presupuesto a LiteRT salvo que hayas fijado un tope adicional de 128, 384 o 768 tokens. Los cinco niveles restantes solicitan 128, 384, 768, 1152 o 1536 tokens a ThinkingConfig, hasta el 75 % de la salida configurada. El cumplimiento del presupuesto depende del modelo. Los modelos de razonamiento fijo pueden consumir todo el límite de salida antes de dar una respuesta. Cuando LiteRT-LM entrega un canal `thought`, ChatLLM lo separa del texto final.
- Gemma 3 exige acceso previo en Hugging Face. La app solicita un token de lectura para la descarga, sin guardarlo en las preferencias. También admite la importación manual. Los otros ocho modelos se descargan con un toque sin abrir el navegador. Ningún modelo viene dentro del APK.
- CPU es la opción inicial. GPU requiere un controlador compatible. La calibración voluntaria mide tres ejecuciones por procesador y guarda la media de las dos últimas por modelo. Si falla la carga de GPU de forma recuperable se intenta con CPU. Si falla durante la generación, la siguiente solicitud usará CPU. La selección indica el backend solicitado, sin garantizar que todas las operaciones usen la GPU.
- Qwen3-4B Thinking y Gemma 4 E2B son experimentales. Qwen3-4B y la carga en GPU conservan el margen de al menos 1 GiB por encima del tamaño del archivo. La estimación específica de Gemma se aplica en CPU.
- La compatibilidad real, la generación y los tiempos de cada variante siguen pendientes de validación en el teléfono. Consulta la [API de LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.21.0/docs/api/kotlin/getting_started.md).

## Pruebas de 3.4.3

Se ejecutaron 117 pruebas JUnit de los módulos de IA y de las instrucciones locales con Temurin 25. Todas pasaron. Cubren, entre otros casos, el orden de la imagen y la pregunta en el mensaje de LiteRT, las rutas de adjuntos, la reserva de contexto, los márgenes de memoria y la interrupción de listas idénticas durante el streaming. La prueba de los objetos de LiteRT requiere Java 25 en JVM por la versión de las clases del SDK. Android usa las clases convertidas a DEX.

El cálculo de π usa la identidad de Machin con enteros de precisión arbitraria para peticiones directas de cifras o decimales. Se comparó la salida compilada con `mpmath` a 1050 cifras de precisión. Coincidieron las primeras 40 cifras, incluido el 3, y 11 consultas entre 1 y 1000 decimales. El cálculo no se aplica a preguntas abiertas ni garantiza la exactitud de otras respuestas del modelo.

## Protocolo de validación pendiente en el Infinix

Probar el arranque en frío con Gemma 4 seleccionado, sin abrir antes otro modelo. En modo avión, enviar texto, una foto con una pregunta, una foto sola y otra pregunta de texto. Verificar el cambio a GPU, la liberación manual y la recuperación tras falta de RAM. Confirmar que una imagen adjunta a Qwen3 de texto no activa un proveedor remoto. Comparar «Dime los 40 primeros números de π» con «Dame 40 decimales de π».

1. Registrar versión Android, memoria libre, temperatura, batería, identificador y hash de cada modelo. Comparar el mismo teléfono, CPU, Qwen3 0.6B INT4 frente a Q4 equivalente si ya está disponible, ventana 4096, sin herramientas, mismo agente y chats limpios. Anotar las diferencias de cuantización, plantilla y muestreo.
2. Probar importación y descarga por separado, cancelar una transferencia y comprobar que un GGUF no se instala. Arrancar en modo avión. Enviar «Escribe los números del uno al cien en español». Medir primera inicialización registrada, cinco cargas tras liberar memoria y cinco turnos con motor residente. La marca de primera carga solo identifica la primera inicialización exitosa registrada por la instalación. La caché de disco puede sobrevivir.
3. Registrar carga en ms, TTFT hasta el primer fragmento de texto, total hasta fin del flujo, velocidad de decodificación de BenchmarkInfo y PSS del proceso en KiB antes/después de inicializar y al acabar. TTFT y total incluyen la espera por el motor. PSS son muestras, no un pico. El panel conserva la última ejecución en memoria. Registrar aparte errores y comparar medianas por escenario. Faltan mediciones frente a la versión anterior.
4. Interrumpir mientras llegan fragmentos, comprobar que cesa el trabajo y repetir. Probar seguimiento de una palabra de control en el mismo chat, otro chat limpio, cambio de rama, historial largo, reinicio, descarga de RAM, borrado de copia y selección posterior. Verificar chat OpenRouter, MCP y Hermes con servidores autorizados en dispositivos de prueba.

## Versión anterior de referencia con CPU

- APK playDebug ARM64, SHA-256 `e519f2d02daa319d1b943b618bb3005898d305f17444e955379840705a435a8d`.
- Gradle completó assemblePlayDebug. Los APK ARM64, x86_64 y universal pasaron apksigner verify y zipalign a 16 KiB. En los tres se comprobó la presencia de LiteProvider y liblitertlm_jni, y la ausencia de las clases de los dos motores retirados, de sus bibliotecas libchat y libggml y de la anterior URL local.
- Pasaron LiteTest, LocalMigrationTest y dos casos FindProviderTest. La normalización respeta proveedores personalizados y conserva el identificador de LiteRT-LM.
- Se retiraron los adaptadores locales, gestores, preselección sin red, código JNI, controles de hardware y pruebas exclusivas de los motores retirados. Los archivos de modelos anteriores se conservan. Antes de enviar en chats antiguos revisa el selector, porque una selección ausente puede volver al modelo predeterminado del asistente.
- Esta compilación no se instaló en Android. El emulador requiere más espacio libre del disponible. Quedan pendientes inferencia, cancelación, mediciones y pruebas en línea. No se descargaron pesos.

## Herramientas locales y razonamiento

LiteOutput separa el canal thought y las etiquetas de razonamiento antes de interpretar solicitudes. DeepSeek R1 del catálogo puede omitir la apertura. Si falta el cierre de un razonamiento implícito, el turno falla sin ejecutar su contenido.

El adaptador admite una solicitud por paso y hasta cuatro operaciones con aprobación individual. Conserva la comprobación de permisos de ChatToolFactory. Puede solicitar terminal, archivos, búsqueda web, consulta de documentos, lectura de recuerdos, creación de archivos nuevos de memoria y adiciones con control de versión. Las operaciones repetidas con idéntica entrada se rechazan. Un fallo detectado o una denegación obliga a resumir sin más herramientas. El modelo recibe hasta 1800 caracteres de resultados como datos no fiables.

El agente puede usar `discover_mcp`. Las herramientas MCP pertinentes se añaden solo si su definición cabe en el presupuesto local de 1800 caracteres para esquemas. Las que no caben se omiten enteras. El adaptador reconoce tipos JSON básicos y estructuras explícitas. No implementa todo JSON Schema ni garantiza que un modelo pequeño genere una llamada válida. No admite procesos en segundo plano a través de este adaptador.

Las descargas del catálogo son trabajos únicos de WorkManager con restricción de red y progreso en primer plano. Las transferencias se serializan. Una respuesta parcial debe coincidir con el intervalo pendiente. Se valida tamaño y SHA-256 antes de registrar el modelo. Un token de Hugging Face se conserva solo en memoria y puede solicitarse de nuevo si se interrumpe la tarea.
