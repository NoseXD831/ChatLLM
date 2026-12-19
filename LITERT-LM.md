# ChatLLM · LiteRT-LM en evaluación

Base dd4ba15. En Configuración → Proveedores → Local, la tarjeta de Qwen3 permite descargar explícitamente desde Hugging Face o importar con el selector de Android. Elige después Qwen3-0.6B · INT4 · LiteRT-LM en el selector del chat. «Cargar en memoria» precarga el modelo, sin cambiar conversaciones. «Eliminar copia local» conserva el archivo original externo. La aplicación no convierte GGUF.

## Arquitectura y alcance

- Android minSdk 26, target 37. El AAR de LiteRT-LM 0.21.0 y los AAR de LiteRT 2.5.0 declaran minSdk 24 y distribuyen arm64-v8a y x86_64. Se excluye litert-gpu y se usa Backend.CPU(). No se añade QNN. LiteRT-LM es el único motor local. Se conservan los avisos legales históricos.
- ProviderManager enruta el UUID reservado a LiteProvider. Reutiliza el registro serializable existente de modelos, ChatRequestFactory y StreamChunkHandler. OfflineChoice conserva la selección explícita. Los proveedores externos y su transporte permanecen separados. La normalización de preferencias descarta solo los dos UUID internos retirados. La búsqueda web externa sigue disponible.
- LiteWeights acepta exclusivamente tamaño y SHA-256 de la revisión indicada. Copia temporal en noBackupFilesDir, publicación por rename, sin descargar al arrancar. Un archivo correcto acredita procedencia e integridad. Su ejecución en este dispositivo aún requiere una prueba.
- LiteRuntime serializa el acceso al motor y libera los pesos con presión de memoria, manualmente y tras dos minutos de inactividad. Reutiliza Engine y su directorio de caché. Crea una Conversation por solicitud con instrucciones e historial textual por roles. Esto permite regenerar y cambiar de rama sin compartir KV entre chats. No hay reutilización incremental de KV entre turnos. El límite de 4096 incluye entrada y salida. No hay poda por token exacto. Evitar historiales extensos durante esta prueba.
- sendMessageStream alimenta el flujo normal de texto. El cierre anticipado solicita cancelProcess y se cierra la conversación. La inicialización nativa puede terminar antes de atender una cancelación. La fase cubre solo texto. Quedan pendientes visión, llamadas a herramientas, razonamiento separado y paridad de parámetros de muestreo.

## Evidencia de modelos

| Fuente | Artefacto y memoria | Decisión |
|---|---|---|
| [Qwen3 0.6B](https://huggingface.co/litert-community/Qwen3-0.6B/tree/8d42ab5f1db14cad987fac57aeb17d070f9e180d) | Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm, 343490560 bytes, INT4, CPU desde 0.18 según la ficha, 4096 tokens. RAM pendiente para esta variante | Único artefacto admitido en evaluación |
| [Gemma 3 270M](https://huggingface.co/litert-community/gemma-3-270m-it) | gemma3-270m-it-q8.litertlm, 304005120 bytes, acceso condicionado. RAM sin verificar | Sin descarga integrada |
| [Phi 4 Mini](https://huggingface.co/litert-community/Phi-4-mini-instruct) | Q8 EKV4096, 3910090752 bytes. La ficha indica pico RSS CPU de 5308 MB | Pendiente de probar la plantilla y presión de memoria |
| [DeepSeek R1 Distill Qwen 1.5B](https://huggingface.co/litert-community/DeepSeek-R1-Distill-Qwen-1.5B) | Q8 EKV4096, 1833451520 bytes. La ficha indica pico RSS CPU de 2221 MB | No extrapolar a otros DeepSeek |
| [Multimodalidad](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.21.0/docs/api/kotlin/getting_started.md) | La API contempla imágenes y audio según el paquete y backend configurados. Memoria y versión específica por verificar | Ningún modelo visual habilitado |

Los valores publicados corresponden a pruebas de terceros. El tamaño en disco no determina el mínimo de RAM. Fuentes adicionales [LiteRT](https://github.com/google-ai-edge/LiteRT), [LiteRT-LM](https://developers.google.com/edge/litert-lm), [Conversation](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.21.0/kotlin/java/com/google/ai/edge/litertlm/Conversation.kt) y [POM](https://dl.google.com/dl/android/maven2/com/google/ai/edge/litertlm/litertlm-android/0.21.0/litertlm-android-0.21.0.pom).

## Protocolo de validación pendiente en el Infinix

1. Registrar versión Android, memoria libre, temperatura, batería, identificador y hash de cada modelo. Comparar el mismo teléfono, CPU, Qwen3 0.6B INT4 frente a Q4 equivalente si ya está disponible, ventana 4096, sin herramientas, mismo agente y chats limpios. Anotar las diferencias de cuantización, plantilla y muestreo.
2. Probar importación y descarga por separado, cancelar una transferencia y comprobar que un GGUF no se instala. Arrancar en modo avión. Enviar «Escribe los números del uno al cien en español». Medir primera inicialización registrada, cinco cargas tras liberar memoria y cinco turnos con motor residente. La marca de primera carga solo identifica la primera inicialización exitosa registrada por la instalación. La caché de disco puede sobrevivir.
3. Registrar carga en ms, TTFT hasta el primer fragmento de texto, total hasta fin del flujo, velocidad de decodificación de BenchmarkInfo y PSS del proceso en KiB antes/después de inicializar y al acabar. TTFT y total incluyen la espera por el motor. PSS son muestras, no un pico. El panel conserva la última ejecución en memoria. Registrar aparte errores y comparar medianas por escenario. Faltan mediciones frente a la versión anterior.
4. Interrumpir mientras llegan fragmentos, comprobar que cesa el trabajo y repetir. Probar seguimiento de una palabra de control en el mismo chat, otro chat limpio, cambio de rama, historial largo, reinicio, descarga de RAM, borrado de copia y selección posterior. Verificar chat OpenRouter, MCP y Hermes con servidores autorizados en dispositivos de prueba.

## Entrega con motor único

- APK playDebug ARM64, SHA-256 `e519f2d02daa319d1b943b618bb3005898d305f17444e955379840705a435a8d`.
- Gradle completó assemblePlayDebug. Los APK ARM64, x86_64 y universal pasaron apksigner verify y zipalign a 16 KiB. En los tres se comprobó la presencia de LiteProvider y liblitertlm_jni, y la ausencia de las clases de los dos motores retirados, de sus bibliotecas libchat y libggml y de la anterior URL local.
- Pasaron LiteTest, LocalMigrationTest y dos casos FindProviderTest. La normalización respeta proveedores personalizados y conserva el identificador de LiteRT-LM.
- Se retiraron los adaptadores locales, gestores, preselección sin red, código JNI, controles de hardware y pruebas exclusivas de los motores retirados. Los archivos de modelos anteriores se conservan. Antes de enviar en chats antiguos revisa el selector, porque una selección ausente puede volver al modelo predeterminado del asistente.
- Esta compilación no se instaló en Android. El emulador requiere más espacio libre del disponible. Quedan pendientes inferencia, cancelación, mediciones y pruebas en línea. No se descargaron pesos.
