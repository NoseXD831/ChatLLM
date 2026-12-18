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

## Ajuste de rendimiento en el dispositivo

Para medir, abre Proveedores → Local, expande una familia de texto instalada y pulsa **Medir CPU y optimizar**. Cierra otros chats activos y deja enfriar el teléfono. El ensayo usa una consulta fija sin datos de usuario, mide hasta 16 tokens por candidato y guarda el rendimiento de generación por modelo. La comparación incluye entre dos y cuatro hilos según el hardware y dos configuraciones de caché, F16 y Flash Attention con Q8. No puntúa el tiempo de carga ni compara GPU. El resultado puede variar con la carga térmica. La caché Q8 es la opción inicial antes de medir. Los perfiles manuales cambian los hilos sin descartar la elección de caché de la prueba.

Automático usa dos hilos antes de medir y la combinación elegida después de medir. Ahorro evita la precarga y limita a dos hilos. Equilibrado solicita tres y Rendimiento cuatro, sujetos a los núcleos disponibles. El estado térmico grave reduce la carga al inicio del turno. La precarga de texto se limita a CPU con memoria disponible y sin altas temperaturas. El modelo se libera tras cinco minutos sin actividad o ante presión de memoria. Los ajustes de caché afectan al contexto, la cuantización de los archivos sigue siendo Q4_K_M.

## Razonamiento y herramientas

En Qwen3 de texto usa el control de razonamiento del chat. Desactivado solicita respuesta directa. Automático reconoce mensajes largos y palabras como «analiza» o «paso a paso». En Qwen3, Bajo, Medio y Alto permiten hasta 48, 160 y 320 tokens de razonamiento. Automático usa hasta 96 cuando se activa. El motor reserva aproximadamente la mitad del espacio disponible para la respuesta final y puede cerrar antes el bloque. DeepSeek R1 usa su formato propio. Los turnos con razonamiento o herramientas usan CPU incluso si se selecciona GPU.

Las herramientas locales son opcionales en Proveedores → Local para Qwen3 de texto. Se mantienen los permisos del agente y de la tarea. Para probar, usa Preguntarme y una lectura de archivo. Una petición debe ser una única llamada estructurada válida. Los modelos pequeños pueden generar texto en vez de una llamada válida. Activar herramientas añade sus definiciones al contexto y puede aumentar la latencia o superar la ventana. MCP y búsqueda pueden utilizar la red.

## Candidatos investigados

- [Gemma 3 1B IT](https://huggingface.co/unsloth/gemma-3-1b-it-GGUF) ofrece Q4_K_M de 806 MB. Se requieren los términos de Gemma y una plantilla de conversación específica.
- [LFM2 350M](https://huggingface.co/LiquidAI/LFM2-350M-GGUF) requiere comprobar la licencia de Liquid AI y la caché híbrida. La variante optimizada para HIP no es una validación de Android.
- [Phi-4 mini](https://huggingface.co/unsloth/Phi-4-mini-instruct-GGUF) ofrece Q4_K_M de 2,49 GB con licencia MIT. Hay que comprobar sus tokens de control y memoria en ARM64.

El registro de arquitecturas de llama.cpp b6000 incluye gemma3, lfm2 y phi3. No se ofrecen descargas adicionales hasta comprobar las variantes. La variante experimental usa el backend Hexagon de llama.cpp.

### Texto local rápido

En Configuración → Proveedores → Local, activa Texto local rápido y selecciona un modelo local de texto en el chat. El selector del chat conserva la preferencia manual. El modelo efectivo aparece en Última respuesta. La precarga y cada turno usan la misma selección. Para comparar modelos vuelve a ejecutar Medir CPU y optimizar en cada uno tras actualizar. El criterio es tokens por segundo de generación, sin contar la carga ni evaluar la calidad. Si activas herramientas se prioriza la compatibilidad con Qwen. Sin mediciones se prefiere un Qwen ligero y después el de menor tamaño.

El modo usa llama.cpp en CPU y conserva los ajustes manuales para cuando lo desactives. La caché caduca tras 15 minutos de inactividad. Android, la presión de memoria, la temperatura, otra carga o la cancelación pueden liberarla antes. El modo no inicia servidores, no descarga modelos y no sustituye los proveedores cloud, el respaldo manual sin red, Ollama ni visión.

### Razonamiento y revisión experimental

La bombilla controla Qwen3 de texto y el presupuesto de DeepSeek R1 (su plantilla comienza en modo de razonamiento). Qwen3-VL Instruct, SmolVLM2 y SmolLM2 pueden revisar un borrador generado en una primera llamada sin herramientas. La petición real se mantiene como último turno. Se omite la revisión en consultas breves sin indicaciones de análisis, incluso si hay recuerdos extensos. El borrador permanece en memoria durante el turno y no se añade al historial. El modo automático usa una heurística de longitud y palabras clave. Se omite la revisión con calor, menos de 48 tokens disponibles por configuración o falta de contexto. El primer pase usa hasta 256 tokens y como máximo un tercio del límite configurado. La marca 2× en Última respuesta indica que se usó el borrador. Dos pasadas pueden aumentar la latencia y no garantizan exactitud. Ollama sigue su propia configuración.

### Diagnóstico y compilación experimental de Hexagon

Reconstruir la prueba con `bash native/probe.sh` y el NDK 28.2.13676358. En Android 10 o superior se intenta ejecutar ADD de 256 valores FP32 en cada controlador NNAPI de tipo ACCELERATOR, sin dispositivo CPU secundario. NNAPI está obsoleta desde Android 15. Un resultado negativo no excluye el acceso directo a HTP y uno positivo no acredita que el LLM se ejecute en la NPU.

La versión Hexagon incorpora un motor HTP independiente para texto Qwen3 0.6B y 1.7B Q8_0. El resto de formatos conserva la ruta previa. En Configuración → Proveedores → Local, descarga Qwen3 0.6B Q8, elígelo en el chat y ajusta también el modelo fijado si corresponde. Pulsa Probar y activar Hexagon. Solo se activa en el proceso actual. Ante un cierre inesperado, vuelve a abrir la app con la opción desactivada.

Cada activación ejecuta dos productos matriz-vector en HTP0 con pesos FP16 y Q8_0 y entradas FP32. Los tres tensores usan búferes separados. Se comprueban las 128 salidas de cada producto y se rechazan valores no finitos. La tolerancia relativa por elemento es 1/1024 para FP16 y 0,5 % para Q8_0 por la cuantización de las escalas. Son criterios de diagnóstico para estos vectores. El informe muestra aciertos, índice de mayor error absoluto, valor de referencia, valor calculado y error absoluto máximo.

Los códigos 1–3 indican problemas de controlador, sesión DSP o inicialización. Los códigos 4–6 y 8 indican fallos al preparar o ejecutar la prueba. El 7 significa que el resultado numérico no superó la validación. El 9 indica que falta una biblioteca o no se pudo configurar su ruta. El 10 indica presión de memoria o temperatura elevada. Si falla cualquiera de las dos pruebas, la aceleración se mantiene inactiva. La referencia independiente de CPU está en native/htp/test_reference.cpp y se compila con GGML b8100 sin reempaquetado de CPU.

En Última respuesta, MUL_MAT ✓ indica que el planificador completó al menos una multiplicación con salida en un búfer de HTP0. El signo ? indica que no se pudo confirmar. CPU significa que se usó la ruta habitual. Para comparar, utiliza el mismo modelo, contexto breve y nivel de razonamiento, con el teléfono frío. Compara TTFT y tokens/s por separado y distingue la primera carga de las respuestas posteriores. No hay mediciones en el teléfono físico.

Compilación con llama.cpp b8100, NDK 28.2.13676358, Hexagon SDK 6.7.0.0, Hexagon Tools 21.0.04, Ninja y CMake 3.31.6 para los módulos DSP. Usar bash native/htp/build.sh con ANDROID_NDK_ROOT, HEXAGON_SDK_ROOT y HEXAGON_TOOLS_ROOT definidos. La imagen oficial ghcr.io/snapdragon-toolchain/arm64-android:v0.8 incluye el SDK. En este entorno se compiló el puente ARM64 con CMake 3.22.1 y CHATLLM_EXTERNAL_SKELS=ON, y los seis módulos htp-v68/v69/v73/v75/v79/v81 con CMake 3.31.6. Se empaquetan en la carpeta de bibliotecas nativas extraídas. No se incluye el SDK en el APK.
