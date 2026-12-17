# Memoria entre conversaciones

ChatLLM usa la base de datos local del perfil Android. La aplicación actual tiene un usuario local por instalación. Los asistentes y los modelos no son perfiles de usuario. Todos comparten este índice. Los historiales y las memorias editables de cada asistente siguen separados.

## Uso y privacidad

En Configuración → Preferencias → General, **Memoria entre conversaciones** controla el envío de citas al proveedor elegido. Está activada inicialmente. Si cambias de proveedor, puede recibir fragmentos de conversaciones mantenidas con otro. Desactivar el envío conserva el índice local y las memorias originales de RikkaHub se siguen rigiendo por sus propios ajustes. Editar o borrar una conversación actualiza el índice. No se pueden retirar mensajes que ya hayan recibido proveedores.

La memoria automática entre chats está activa por defecto para el perfil y cada asistente. Si desactivaste alguna de las dos opciones, se respeta tu elección. En la configuración de memoria del asistente puedes comprobar el estado e identificar el control global. Los archivos de memoria organizados por el modelo son opcionales y tienen un coste de generación independiente.

El índice recoge extractos de mensajes de la rama seleccionada, incluidas preguntas y respuestas. Las respuestas se etiquetan como contenido no verificado. Se omiten mensajes sintéticos, tareas automáticas y sus respuestas, bloques de código y patrones de secretos. Los enlaces se sustituyen por un marcador. El filtro no detecta todos los datos sensibles. Los adjuntos, razonamiento interno y resultados de herramientas no se indexan directamente. Las citas incluyen el chat, el mensaje, fecha, tipo de fuente y título cuando procede.

## Cambiar el nombre y comprobar la memoria

Mantén pulsada una conversación en la lista y selecciona **Cambiar nombre del chat**. En Historial también puedes usar el lápiz. El nombre manual se conserva si llega después una sugerencia automática. Tras llamar al primer chat «Plan de ventas», abre otro chat y pregunta “¿Qué hicimos en el chat «Plan de ventas»?”. Usa títulos distintos para identificar cada conversación. Las comillas ayudan a identificar el título exacto.

## Implementación

- AppDatabaseFactory crea recall_source y recall_fact en SQLite al abrir la base existente. No se necesita otro servidor ni una clave de embeddings.
- ConversationRepository actualiza el índice en la transacción que guarda el chat. La primera consulta también indexa los chats anteriores pendientes. Este paso puede tardar en historiales grandes.
- GlobalRecall busca con FTS5, normaliza conceptos en español e inglés, usa los mensajes recientes y expande términos que aparecen juntos en distintas citas. Si hay un título único como Chat 1, se prioriza explícitamente esa fuente al nombrarla. Se evitan duplicados y se favorecen coincidencias pertinentes y recientes. El método no garantiza resolver contradicciones expresadas de formas distintas ni todas las paráfrasis.
- ChatRequestFactory.buildStep adjunta un máximo de tres citas después de aplicar las plantillas, en una copia del mensaje saliente. No modifica el historial persistido. Funciona con el chat de ChatLLM. Las sesiones externas de Hermes Gateway son independientes.

## Prueba reproducible

Ejecuta `./gradlew :app:testPlayDebugUnitTest --tests '*GlobalRecallTest'`. Para incluir inferencia real, inicia dos servidores llama.cpp compatibles con OpenAI en localhost, puertos 18761 y 18762, con alias qwen2.5 y qwen3. Se usaron Qwen2.5-0.5B-Instruct y Qwen3-0.6B en GGUF Q4_K_M con razonamiento desactivado. Ejecuta el comando anterior con CHATLLM_INFERENCE=1 y --rerun-tasks. La prueba usa un archivo SQLite temporal, cierra la conexión tras guardar el primer diálogo y consulta desde otro chat con ambos modelos a través del cliente OpenAI de la aplicación. No automatiza la interfaz Android.
