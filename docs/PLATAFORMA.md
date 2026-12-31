# ChatLLM · estado de la ampliación

Compilación de desarrollo basada en el código existente de RikkaHub. Se mantienen la licencia AGPL y los proveedores cloud. No se incluyen credenciales de servicios de prueba.

## Conectores OAuth de 3.4.6

En **Configuración → MCP → +**, ChatLLM ofrece [GitHub](https://github.com/github/github-mcp-server), [Notion](https://developers.notion.com/guides/mcp/get-started-with-mcp) y [Linear](https://linear.app/docs/mcp). Cada opción usa la URL HTTPS oficial de Streamable HTTP y comprueba el emisor. Si la dirección ya existe se reutiliza la ficha. Un servidor deshabilitado o con autorización manual se abre para edición.

### GitHub desde el teléfono

1. Elige **GitHub** en **Configuración → MCP → +**. Si ya tienes una tarjeta de GitHub, pulsa **Conectar**. La compilación 3.4.6 incluye el Client ID público y conserva el de las conexiones personalizadas.
2. Pulsa **Copiar código y abrir GitHub**. Introduce el código solo en [github.com/login/device](https://github.com/login/device). Comprueba el nombre de la aplicación y los permisos. Si el código caduca, solicita otro en ChatLLM.
3. Tras aprobar, vuelve a ChatLLM. Espera a ver **Conectado** y las herramientas. Habilita el servidor en los ajustes MCP del asistente. Los permisos vacíos limitan el acceso a datos públicos. Revisa los permisos adicionales en **Opciones de OAuth** antes de volver a autorizar.

En 3.4.6, si se pierde la conexión durante la espera, ChatLLM reintenta la consulta con el mismo código y aumenta el intervalo entre intentos. Vuelve a la app sin cerrarla. Si el código caduca, pulsa **Conectar** para obtener otro. Esta recuperación requiere que Android mantenga vivo el proceso.

Cuando GitHub entrega un token de renovación, ChatLLM lo guarda junto con su fecha de vencimiento y lo sustituye si GitHub lo rota. Al conectar, sincronizar o llamar a una herramienta se comprueba si falta un minuto o menos para que venza el acceso. Las solicitudes de renovación se procesan una a una por servidor. Si falla la red, se conserva la sesión para reintentar. Si el permiso caduca sin renovación o GitHub rechaza el token de renovación, vuelve a pulsar **Conectar**. Las sesiones iniciadas en 3.4.4 pueden necesitar ese paso una vez.

Para distribuir una compilación propia, registra [tu aplicación de GitHub](https://github.com/settings/applications/new) y activa **Enable Device Flow**. Configura solo el Client ID público mediante la variable de entorno `CHATLLM_GITHUB_MCP_CLIENT_ID` o la propiedad Gradle `chatllm.githubMcpClientId`. El [flujo de dispositivo](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps) usa la página de GitHub y no depende de la URL de retorno local. Nunca incluyas el secreto de cliente ni tokens personales en la compilación.

### Validación

En 3.4.6 pasaron las 20 pruebas JVM de OAuth y MCP. Con respuestas controladas, la misma autorización sobrevivió a un fallo de DNS y a un tiempo de espera agotado. También se probaron respuestas 503 y 429, certificados rechazados, acceso denegado y caducidad del código. El inicio de sesión en un Android físico sigue pendiente.

En 3.4.5, GitHub aceptó el Client ID incluido y emitió un código de dispositivo. Se descartó sin iniciar sesión. Las 16 pruebas JVM pasaron. La rotación, la caducidad y el rechazo de la renovación se probaron con respuestas HTTP controladas. La autorización de una cuenta real y la renovación de sus tokens siguen pendientes de validación en Android.

La app lee el desafío Bearer, descubre los metadatos del recurso y del emisor y utiliza el navegador del sistema. Las respuestas ambiguas, estados ajenos y emisores incorrectos se rechazan. Se conservan las credenciales anteriores hasta que termina el intercambio. El navegador indica recepción de la respuesta. El estado **Conectado** requiere una sesión MCP y la sincronización de las herramientas.

El cliente Kotlin consultó los metadatos públicos de los tres servicios sin iniciar sesión. GitHub anunció autorización de dispositivo, Notion y Linear anunciaron registro dinámico y S256. Las pruebas JVM incluyeron la autorización real en el entorno controlado de [simple-auth v1.29.0](https://github.com/modelcontextprotocol/python-sdk/tree/v1.29.0/examples/servers/simple-auth), el intercambio con PKCE, el rechazo de un verificador incorrecto y las operaciones `initialize`, `tools/list` y `tools/call` con `get_time`. El formulario de laboratorio se envió por HTTP. La interfaz de Android, las pestañas del navegador y las cuentas reales de los tres proveedores requieren validación en un teléfono.

Referencias de implementación y pruebas en el [SDK oficial de TypeScript](https://github.com/modelcontextprotocol/typescript-sdk/blob/main/docs/clients/oauth.md), [MCP Inspector](https://github.com/modelcontextprotocol/inspector) y la [especificación de autorización MCP](https://modelcontextprotocol.io/specification/2025-11-25/basic/authorization).

## Añadir un servidor

* En Configuración → MCP agrega el nombre y la URL HTTPS completa del **endpoint** publicado por el administrador. Selecciona Streamable HTTP o SSE según la documentación. El dominio por sí solo no permite deducir una ruta ni un transporte arbitrarios. Guarda, habilita y revisa el estado. Antes de dar acceso al asistente comprueba el destino y las herramientas.
* Para OAuth se consulta el desafío HTTP y los metadatos del recurso protegido (RFC 9728), del emisor (RFC 8414 u OIDC) y del registro dinámico (RFC 7591). Si se detecta OAuth compatible, inicia la autorización y verifica el dominio en el navegador. El cliente utiliza código, state, PKCE S256 y retorno local. Se admiten registros con none o client_secret_post. Un proveedor propietario, un cliente preaprobado o un retorno no permitido pueden requerir configuración específica. La desconexión local no garantiza revocación remota. Si hace falta, revoca el permiso en el proveedor.
* En Configuración → Búsqueda añade SearXNG. Pega la URL HTTPS de la instancia o la de búsqueda terminada en /search, sin consulta ni contraseña. Deja los motores en blanco para usar los de la instancia. El cliente solicita format=json. Si se exige HTTP Basic, introduce los datos en los campos correspondientes. Una página HTML de acceso, un desafío interactivo o una instancia sin salida JSON impiden la integración. Comprueba el resultado con una consulta sin datos privados.
* Al editar la URL vuelve a introducir las credenciales. Los registros de MCP y búsqueda se cifran en DataStore mediante Android Keystore. No traslades las preferencias cifradas entre instalaciones. El cifrado no cubre por sí solo exportaciones, copias de seguridad externas ni contenido que el usuario envíe al modelo.

## Dependencias y alcance

1. GlobalRecall conserva el índice SQLite y la procedencia por mensaje. ChatRequestFactory aplica la opción de contexto compartido. Se excluyen los encargos automáticos de la extracción. Los documentos tienen su propio índice y no se convierten en recuerdos.
2. ChatToolFactory y AgentLoop filtran las herramientas por asistente y por paso. ToolCatalog selecciona herramientas MCP bajo demanda y conserva sus esquemas. El descubrimiento es léxico y paginado. Una herramienta individual puede superar el presupuesto del proveedor. No se validaron todos los límites comerciales.
3. El workspace conserva la terminal existente. Se añadieron políticas del asistente, avisos ante comandos ausentes y acciones de instalación revisables para paquetes Debian. El permiso de shell implica capacidades amplias dentro del entorno. No hay aislamiento completo de red por comando, permisos temporales por tarea ni resolución automática general de dependencias.
4. ProjectLibrary importa texto, Markdown, CSV, PDF y DOCX, fragmenta y recupera por FTS con ubicación. Sin OCR ni embeddings. ProjectControls organiza documentos por asistente y espacio. DelegationTool exige permiso en ambos asistentes y el mismo espacio. AssistantTask programa encargos diferidos con WorkManager, sujeto al sistema y la conectividad. No equivale a un editor de flujos recurrentes.
5. ChatMessageTools aprovecha los eventos del chat y sus tarjetas. Falta cobertura de eventos externos, entre ellos autorizaciones fuera del chat. La ocultación de secretos conocidos no garantiza ocultar cualquier salida arbitraria de un comando.
6. SearXNG funciona como servicio externo. El cliente extrae HTML estático por HTTPS con restricciones de destino y tamaño. No se empaqueta Python ni un navegador. El servidor Python requiere dependencias, configuración y supervisión propias. No se midieron RAM, almacenamiento ni compatibilidad de su ejecución local en Android ARM.
7. Se investigó Obscura v0.2.9 (Apache 2.0) como proceso MCP en Linux. Respondió a initialize y tools/list con ocho herramientas en modo slim. La notificación de inicialización fue rechazada y no se verificó extracción dinámica. No se distribuye el binario.
8. Hermes Gateway sigue siendo opcional. El modo local usa /api/ws y los subprotocolos hermes-gateway-v1 y hermes-gateway-ticket.<ticket> según el cliente oficial. Solicita un ticket nuevo en cada conexión. No ejecuta comandos en Termux. Falta validar la sesión real en el teléfono.
9. El selector de idioma permite automático, español e inglés. Persistencia mediante preferencias. Se retiraron enlaces promocionales en Acerca de. Quedan textos heredados en inglés y falta la revisión visual completa. El inventario de recursos se genera con tools/audit/locales.py.

## Referencias y pruebas controladas

* https://github.com/modelcontextprotocol/python-sdk/tree/v1.29.0/examples/servers/simple-auth
* https://modelcontextprotocol.io/specification/2025-11-25/basic/authorization
* https://docs.searxng.org/dev/search_api.html y https://github.com/searxng/searxng
* https://github.com/h4ckf0r0day/obscura y https://github.com/NousResearch/hermes-agent
* https://developer.android.com/develop/background-work/background-tasks/persistent

ControlledServicesTest solo se ejecuta con CHATLLM_LAB=1. Requiere el ejemplo oficial simple-auth con emisor localhost puerto 9000 y recurso Streamable HTTP estricto localhost puerto 18901, y SearXNG en loopback puerto 18888 con JSON y motores SQLite de documentación. Las pruebas usan el formulario de demostración local. No prueban Custom Tabs, la interacción de una cuenta real ni el funcionamiento de motores externos.

## Repetición de las pruebas

En un entorno aislado instala las dependencias de los proyectos oficiales indicados. Desde examples/servers/simple-auth del SDK Python de MCP v1.29.0 inicia en procesos separados el emisor y el recurso con NO_PROXY=localhost,127.0.0.1. Limita el acceso a loopback. No conserves registros de los servicios de demostración con credenciales o códigos.

```sh
python3 -c 'from mcp_simple_auth.auth_server import main; main()' --port 9000
python3 -m mcp_simple_auth.server --port 18901 --auth-server http://localhost:9000 --transport streamable-http --oauth-strict
```

Desde el checkout de SearXNG, PYTHONPATH=. python3 /ruta/ChatLLM/tools/lab/searx_lab.py prepara un índice temporal a partir de las dos fuentes oficiales. Este script empaquetado adapta la preparación del laboratorio original y se comprobó su sintaxis. Los resultados registrados provienen del laboratorio original.

Desde ChatLLM ejecuta la prueba y luego detén los tres procesos.

```sh
CHATLLM_LAB=1 bash gradlew :app:testPlayDebugUnitTest --tests '*ControlledServicesTest' --tests '*McpConnectorTest' --rerun-tasks
```

La compilación :app:assemblePlayDebug y la selección de pruebas de app, ai y search finalizaron correctamente. Pasaron 346 pruebas. Se omitió optionalLocalInference para evitar usar modelos locales. El conjunto separado :oauth:testDebugUnitTest quedó fuera por falta de androidx.activity:activity:1.9.0 en la caché sin conexión. Las pruebas de integración de app sí ejecutaron el cliente OAuth. El emisor aceptó el verificador correcto y rechazó uno distinto con HTTP 400. El recurso protegido respondió a initialize con serverInfo. SearXNG devolvió la página de documentación con título, URL, fragmento y motor. No se validaron renovación, revocación ni OAuth propietario con esos servicios.

El APK universal de depuración pasó apksigner verify y zipalign -c 4. SHA-256 del APK `7e3bcfc9ada939d0194967cc4117eb0c62880d86be60f24d1f6b14231d97ecb9`. No es una firma de producción. No se ha comprobado la aceptación por Play Protect.

## Android

Se instaló la actualización universal con adb install -r en un emulador Android 8.1 x86_64. Durante el arranque apareció un aviso de lentitud de System UI. Tras esperar se abrió el chat en inglés en modo automático. Se navegó a Settings → Preferences → General y se eligió Español. Se comprobó el valor es en preferencias, se forzó la detención y se volvió a iniciar la aplicación. Aparecieron el splash de ChatLLM, «Nuevo chat» y «Chatea con la IA». En General aún se ven «IM mode» y su descripción en inglés. No se cerró la auditoría visual. El inventario incluye también literales técnicos que requieren clasificación manual.

Faltan pruebas con un proveedor cloud y cuentas reales, autenticación en Custom Tabs, transferencia de datos entre dispositivos, instalación de paquetes, permisos del shell, importación real de documentos en Android, colaboración y automatizaciones de extremo a extremo, un Gateway de Termux y escenarios de batería y pérdida de red. El reinicio de memoria se probó reabriendo SQLite en JVM, sin una conversación real con un proveedor en el emulador.
