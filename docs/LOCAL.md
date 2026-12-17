# Modelos locales de ChatLLM

En Android ARM64 abre Configuración → Proveedores → Modelos locales. Mantén la pantalla de proveedores abierta hasta que termine la descarga. El archivo se comprueba por tamaño y SHA-256 antes de activarse. Los modelos se guardan en el almacenamiento privado sin copia de seguridad de Android. Para eliminar un archivo, abre el mismo menú y confirma la eliminación.

En el selector del chat, elige Qwen · Local para inferencia de texto en CPU sin red. La conversación pasa por la misma preparación de mensajes y memoria que los demás proveedores. No se envían definiciones de herramientas al motor integrado. El modelo se libera al terminar o cancelar la generación. Ventana de 4096 tokens. Si el contexto excede el límite se omiten turnos antiguos y se conserva el mensaje de sistema.

Para el modo automático marca Respaldo automático en un modelo instalado y elige un modelo cloud en el chat. Android debe informar que la red carece de Internet validado al iniciar el turno para que se use el respaldo. No reintenta peticiones fallidas en otro proveedor. Al recuperar la conexión, el próximo mensaje y el historial de la conversación pueden enviarse al proveedor cloud. Para mantener la conversación local selecciona el modelo local manualmente y revisa las funciones auxiliares como generación de títulos, OCR y herramientas web que tienen su propia configuración.

Ollama es independiente y opcional. No se necesita Termux para los modelos integrados.

## Compilación

El binario ARM64 incluido se reconstruye en Linux con Android NDK 28.2.13676358 y CMake 3.22.1 mediante `bash native/build.sh`. La versión de llama.cpp es b6000, con licencia MIT adjunta. El script comprueba el archivo fuente mediante SHA-256. Después se puede ejecutar `bash gradlew :app:assemblePlayDebug`.

El catálogo apunta a [Qwen3 0.6B](https://huggingface.co/Qwen/Qwen3-0.6B-GGUF) y [Qwen3 1.7B](https://huggingface.co/Qwen/Qwen3-1.7B-GGUF). Los pesos Q8 se descargan por separado. No se distribuyen dentro del APK.

La prueba DeviceProviderTest.realDeviceStream requiere CHATLLM_WEIGHTS apuntando al directorio con Qwen3-0.6B.gguf y la versión JNI compilada para el anfitrión en ai/src/testDebug/jniLibs. Sin modelo se omite.
