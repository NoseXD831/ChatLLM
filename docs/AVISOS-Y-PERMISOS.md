# ChatLLM · Avisos, permisos y MCP

## Avisos

En Configuración → Preferencias → Notificaciones, activa **Avisar al terminar una respuesta** y permite las notificaciones de Android. La opción adicional **Avisar también con ChatLLM abierto** controla los avisos en primer plano. La preferencia general previa se conserva. Los avisos de progreso son independientes y pueden mostrar contenido durante la generación.

La notificación final muestra el nombre del asistente o modelo y «Respuesta lista. Toca para abrir el chat». Cada conversación conserva su último aviso. Se emite al recibir Completed del agente. Una respuesta puede explicar un error de una herramienta. El aviso no garantiza que una acción externa se haya realizado, ni espera a procesos de terminal que continúen por separado. Si Android detiene la aplicación antes de terminar la generación, es posible que no haya aviso.

## Solicitudes de permiso en Android

En Configuración → Preferencias → Notificaciones activa **Solicitudes de permiso** y permite los avisos en Android. La opción está habilitada inicialmente si ya diste permiso de notificaciones. Es independiente de los avisos de respuesta terminada. Para recibir solicitudes en cada operación, selecciona **Preguntarme** en el asistente.

Cuando el agente esté esperando aprobación aparecerán su nombre y el de la herramienta. Despliega la notificación para ver **✓ Aprobar** y **✕ Rechazar**. Desbloquea el teléfono antes de decidir. Toca el cuerpo del aviso para revisar los argumentos en el chat antes de autorizar una acción sensible. Los botones solo deciden una operación y no modifican permisos permanentes. Descartar el aviso deja la solicitud pendiente en la conversación.

Las decisiones se validan contra la conversación activa, el mensaje, la llamada y sus argumentos. Si hay varias herramientas pendientes, se muestra una por turno. El agente continúa al resolver todo el grupo. Las preguntas que requieren texto se contestan dentro del chat. Si el teléfono detiene la aplicación o silencia el canal de notificaciones, revisa las solicitudes en el chat.

## Permisos de tareas

En la edición del asistente abre Basic → Permisos de tareas y guarda el cambio. Si antes habías desactivado la confirmación general, se respetan tus ajustes anteriores hasta que elijas un modo.

- Ningún permiso deja al asistente sin herramientas de ChatLLM. Conserva el chat y las preferencias de contexto, memoria y proveedor.
- Preguntarme solicita aprobación por operación. El descubrimiento interno del catálogo autorizado se hace localmente.
- Todos los permisos omite las confirmaciones individuales para herramientas habilitadas en chats interactivos. Incluye terminal, instalaciones, archivos y operaciones de escritura en servidores MCP si están permitidas. El shell puede acceder a todo lo que tenga disponible en su entorno. Usa este modo solo con herramientas y espacios de confianza.

Las preguntas del asistente siguen requiriendo respuesta. Las ejecuciones programadas y delegadas conservan la revisión. Cambia a Preguntarme o Ningún permiso para revocar la autorización automática. Detén por separado cualquier comando que ya esté en curso. El modo no concede permisos del sistema ni sustituye el inicio de sesión de un servidor.

## GitHub MCP

1. En https://github.com/settings/applications/new registra tu propia **OAuth App**. Puedes usar el nombre ChatLLM personal y la página https://github.com/NoseXD831/ChatLLM como inicio. Si GitHub exige callback, utiliza http://localhost:52134/oauth/callback, el retorno local de ChatLLM. El flujo de dispositivo no utiliza esa redirección. Activa **Enable Device Flow**. Copia solo el **Client ID** público. No generes ni compartas un Client Secret.
2. Configura Streamable HTTP con https://api.githubcopilot.com/mcp/ y guarda. Para OAuth quita antes cualquier cabecera Authorization manual. Conserva el token anterior de forma segura si piensas volver a utilizarlo.
3. Activa el servidor y pulsa Autorizar en la lista MCP. Introduce el Client ID. Deja los permisos vacíos para acceso público. Los permisos opcionales se escriben separados por espacios. Limita el acceso a lo necesario. El permiso repo puede conceder acceso amplio a repositorios privados. Si necesitas limitar el acceso a un solo repositorio considera un token de permisos específicos.
4. Copia el código temporal que aparece en pantalla, abre https://github.com/login/device desde el botón e introduce el código. Comprueba el nombre de tu aplicación y los permisos antes de aceptar. Regresa a ChatLLM para comprobar la conexión. Si el código caduca o Android detiene el proceso, vuelve a empezar.
5. Borrar credenciales OAuth locales elimina la autorización guardada en la app. Para revocar el permiso en GitHub usa https://github.com/settings/applications.

El flujo por dispositivo se limita a la URL oficial indicada. Otros servidores compatibles conservan OAuth con PKCE. Los proveedores con registro obligatorio o métodos propietarios pueden necesitar configuración adicional.

Referencias oficiales
- https://github.com/github/github-mcp-server
- https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps#device-flow
