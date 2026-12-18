# Modelos locales de ChatLLM

En Android ARM64 abre Configuración → Proveedores → Local. Mantén la pantalla de proveedores abierta hasta que termine la descarga. El archivo se comprueba por tamaño y SHA-256 antes de activarse. Los modelos se guardan en el almacenamiento privado sin copia de seguridad de Android. Para eliminar un archivo, abre el mismo menú y confirma la eliminación.

En el selector del chat, elige la familia Local y un modelo descargado para conversar sin red. La conversación pasa por la misma preparación de mensajes y memoria que los demás proveedores. No se envían definiciones de herramientas al motor integrado. En CPU, el último modelo de texto permanece en memoria hasta 5 minutos tras una respuesta correcta si hay recursos. Se reutilizan únicamente los tokens iniciales idénticos. Cambiar de modelo, cancelar o recibir un aviso de memoria libera la caché. Ventana de 4096 tokens. Si el contexto excede el límite se omiten turnos antiguos y se conserva el mensaje de sistema.

Para el modo automático marca Respaldo automático en un modelo instalado y elige un modelo cloud en el chat. Android debe informar que la red carece de Internet validado al iniciar el turno para que se use el respaldo. No reintenta peticiones fallidas en otro proveedor. Al recuperar la conexión, el próximo mensaje y el historial de la conversación pueden enviarse al proveedor cloud. Para mantener la conversación local selecciona el modelo local manualmente y revisa las funciones auxiliares como generación de títulos, OCR y herramientas web que tienen su propia configuración.

Ollama es independiente y opcional. No se necesita Termux para los modelos integrados.

## Familias de modelos

La pestaña APIs mantiene la lista de proveedores de red. En Local, abre una familia y pulsa Descargar. El tamaño indicado suma los archivos necesarios. La app verifica cada archivo antes de ofrecer el modelo en el selector del chat.

| Familia | Uso | Descarga aproximada |
| --- | --- | --- |
| DeepSeek R1 Distill Qwen 1.5B | Texto | 1,12 GB |
| SmolLM2 360M Instruct | Texto | 271 MB |
| SmolVLM2 500M | Imágenes y texto | 412 MB |
| Qwen3-VL Instruct 2B | Imágenes y texto | 1,55 GB |
| Qwen3-VL Instruct 4B | Imágenes y texto | 2,95 GB |

Los modelos nuevos son Q4_K_M. Los visuales añaden automáticamente un proyector Q8_0 y usan CPU con llama.cpp b8100 y mtmd. Adjunta una o dos fotos locales en el mismo mensaje. El motor toma las imágenes del turno más reciente con fotos y conserva el texto del historial. Las imágenes grandes se reducen antes de procesarlas. No admite vídeo.

[DeepSeek](https://huggingface.co/unsloth/DeepSeek-R1-Distill-Qwen-1.5B-GGUF) y [SmolLM2](https://huggingface.co/unsloth/SmolLM2-360M-Instruct-GGUF) proceden de Unsloth. SmolVLM2 combina [pesos de mradermacher](https://huggingface.co/mradermacher/SmolVLM2-500M-Video-Instruct-GGUF) con el [proyector de ggml-org](https://huggingface.co/ggml-org/SmolVLM2-500M-Video-Instruct-GGUF). Qwen publica los dos archivos de cada Qwen3-VL. Las versiones y huellas se fijan en DeviceProvider.kt.

## Aceleración de texto en ARM64

En Local puedes descargar [Qwen3 0.6B Q4_K_M de Unsloth](https://huggingface.co/unsloth/Qwen3-0.6B-GGUF) (397 MB), [Qwen3 1.7B Q4_K_M de Unsloth](https://huggingface.co/unsloth/Qwen3-1.7B-GGUF) (1,11 GB) o [Qwen3 4B Q4_K_M de Qwen](https://huggingface.co/Qwen/Qwen3-4B-GGUF) (2,50 GB). Los modelos anteriores Q8 mantienen sus nombres, archivos y selección. Las variantes Q4 se descargan de forma independiente.

- CPU usa la biblioteca independiente sin Vulkan.
- Automático usa CPU. DeepSeek local usa CPU incluso si se selecciona GPU. En otros modelos de texto, Híbrido solicita 12 capas a Vulkan y GPU solicita todas las capas compatibles.
- Al iniciar una respuesta se comprueban Android 12+, Vulkan 1.2, la alerta térmica y la RAM disponible (peso del archivo más 1 GB). Si no se cumplen estos requisitos se utiliza CPU. Esto no garantiza que el modelo quepa en memoria.
- Si Vulkan devuelve un fallo recuperable antes del primer token, se reintenta en CPU. Un cierre del proceso por el controlador gráfico o por falta de memoria no admite ese reintento.
- Al volver a Proveedores → Local se muestra el modo de la última generación y el tiempo hasta el primer token (TTFT) desde el inicio de la ejecución del proveedor, además de los tokens por segundo entre el primer y el último token. No incluye la carga ni el procesamiento inicial. El modo indica la estrategia solicitada al motor y no mide el porcentaje de utilización de la GPU.

Para comparar, usa el mismo modelo, instrucciones y pregunta en dos chats nuevos y cambia solo la aceleración. Espera a que se enfríe el dispositivo entre pruebas. No hay garantía de que Vulkan sea más rápido.

## Compilación

El binario ARM64 incluido se reconstruye en Linux con Android NDK 28.2.13676358 y CMake 3.22.1 mediante `bash native/build.sh` para CPU y `bash native/build.sh ../build/native vulkan` para Vulkan. Para visión ejecuta también `bash native/vision.sh`. La versión de llama.cpp para texto es b6000, con licencia MIT adjunta. El script comprueba el archivo fuente mediante SHA-256. Después se puede ejecutar `bash gradlew :app:assemblePlayDebug`.

Para instalaciones anteriores se mantienen los Q8 de [Qwen3 0.6B](https://huggingface.co/Qwen/Qwen3-0.6B-GGUF) y [Qwen3 1.7B](https://huggingface.co/Qwen/Qwen3-1.7B-GGUF). Las descargas nuevas del modelo de lenguaje son Q4_K_M. Los Q8 que ya estén en el teléfono permanecen disponibles hasta que los elimines. Para cambiar a Q4, descarga esa variante y selecciónala en el chat. No se distribuyen dentro del APK.

La prueba DeviceProviderTest.realDeviceStream requiere CHATLLM_WEIGHTS apuntando al directorio con Qwen3-0.6B.gguf y la versión JNI compilada para el anfitrión en ai/src/testDebug/jniLibs. Sin modelo se omite.
