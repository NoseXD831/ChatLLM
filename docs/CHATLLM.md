# ChatLLM · informe de migración local

## Procedencia y alcance

El remoto origin apunta a https://github.com/NoseXD831/ChatLLM.git. GitHub lo identificó como repositorio vacío, sin relación de fork. Tras recibir autorización se incorporó la revisión [526cc33](https://github.com/rikkahub/rikkahub/tree/526cc33d97ae9c514157c20ebac0ade4d3f5e071) de upstream en dev/chatllm. Se conserva LICENSE (AGPL-3.0), el historial disponible del clon superficial, la atribución y la documentación original. No se creó ningún commit ni se hizo push. Las modificaciones locales de diciembre de 2026 deben distribuirse con su código fuente correspondiente bajo AGPL-3.0. Si se ofrece el servicio modificado a través de la red, los usuarios remotos deben tener acceso a ese código.

Se conserva RikkaHub 3.4.0 con Kotlin 2.5.0, Android Gradle Plugin 9.4.1, Gradle 9.6.0, Compose Material 3, Navigation 3, Koin y OkHttp 5.5.1. La aplicación mantiene me.rerere.rikkahub y el sufijo .debug. No actualiza la aplicación anterior com.hermeslocal.app ni migra su base de datos. Una instalación de RikkaHub con igual identificador y distinto certificado puede impedir la instalación. No desinstales una aplicación con datos sin exportarlos.

## Cambios y límites

- El nombre de Android, la pantalla de inicio y los recursos adaptativos vectoriales usan ChatLLM. El tema predeterminado para instalaciones nuevas combina negro, blanco y amarillo. Se mantienen los demás temas y las opciones de personalización.
- Se conservan ChatService, sesiones y conversaciones de RikkaHub, Room, selector, proveedores, OpenRouter, streaming, Markdown, código, adjuntos, archivos, regeneración, copiado, MCP, Skills, memoria y Workspace. El único cambio funcional en ChatVM hace opcionales los eventos de Firebase cuando falta app/google-services.json. La exportación utiliza el nuevo símbolo. No se importó el chat de la aplicación anterior ni la UI de Hermes Mobile.
- Configuración → Integraciones → Hermes Gateway es el único acceso nuevo. El ViewModel de la Activity posee un cliente independiente. La conexión permanece al volver al chat, se cierra al desactivar o destruir la Activity y nunca redirige solicitudes de RikkaHub. La integración arranca desactivada. Se guardan la preferencia y el origen de conexión simple, sin claves.
- El usuario confirma la conexión, la creación o reanudación de una sesión, el envío y la interrupción. La consulta de herramientas muestra grupos y recuentos del servidor. El modelo remoto conserva la política de permisos de Hermes. La app muestra solicitudes de aprobación sin concederlas ni resolverlas. No ejecuta llamadas autónomas, no importa los grupos como servidores MCP y no sustituye las Skills locales de RikkaHub.
- Reconexión manual, sin repetir mensajes. No implementa el navegador OAuth/PKCE, gestores de túneles, renovación OAuth, reproducción de eventos perdidos, client.hello avanzado, adaptadores de autoridad canónica ni paridad completa con Hermes Mobile. Al cerrarse la sesión se vuelve a autenticar. Solo se muestran las 30 sesiones recientes y los últimos 30 mensajes al reanudar.

## Evidencia del protocolo

Se estudió [Hermes Mobile 5.1.1](https://github.com/Hy4ri/hermes-mobile/tree/11454b6a9a2125f1de28ebb708d75d2763582972), Kotlin 2.4.21, AGP 9.5.3, Compose, Room, Retrofit y OkHttp. Su contrato de prueba coincide byte por byte con [OpenRPC oficial de Hermes](https://github.com/NousResearch/hermes-agent/blob/c754c1e6f45c0bac8669163ae020f81f416725f2/apps/shared/src/gateway-contract.openrpc.json), blob fce50ae9042e524b908ee5a044492225798ef40c del 13 de diciembre. No representa un requisito mínimo de versión. La [revisión próxima al canary del usuario](https://github.com/NousResearch/hermes-agent/blob/2393ce97cbb4a2ff2151001d7043b2271efeb57b/apps/shared/src/gateway-contract.openrpc.json) también publica las operaciones utilizadas. No se conoce el hash exacto del paquete apt v0.23.6+canary.20261204T064749Z.

1. GatewayAuth y AuthLoginViewModel parten del servidor configurado. Consultan GET /api/status y, para acceso protegido, /api/auth/providers. ChatLLM utiliza el origen indicado y auth_required. Solo admite HTTP en loopback. Para el mismo Android usa http://127.0.0.1:9119 si hermes serve sigue escuchando ahí. La aplicación abre conexiones salientes con permiso INTERNET. No requiere cambiar el bind a 0.0.0.0. Un perfil Android aislado, una VPN o políticas del fabricante pueden impedirlo. No se presupone que 9119 sea el servidor OpenAI, ni se cambió Termux.
2. La [inicialización oficial](https://github.com/NousResearch/hermes-agent/blob/2393ce97cbb4a2ff2151001d7043b2271efeb57b/hermes_cli/web_server_dashboard.py) puede entregar solo el token local en GET / aunque no haya interfaz web. El cliente usa /api/ws con token en ese modo. Con puerta de autenticación, un usuario y contraseña basic pasan por POST /auth/password-login. Una cookie de sesión en memoria o un token nativo Bearer permite POST /api/auth/ws-ticket y luego /api/ws con ticket de un solo uso. Véanse AuthPayloads, WsTransport y las [rutas oficiales](https://github.com/NousResearch/hermes-agent/blob/c754c1e6f45c0bac8669163ae020f81f416725f2/hermes_cli/dashboard_auth/routes.py). Sin redirecciones ni registro de credenciales.
3. Tras gateway.ready se comprueba session.list. La sesión se abre con session.create o session.resume. Para prompt.submit e interrupción se usa el session_id de la respuesta, no el identificador persistido del historial. RpcChannel, SessionPrompt, EventParser y [la sonda oficial](https://github.com/NousResearch/hermes-agent/blob/2393ce97cbb4a2ff2151001d7043b2271efeb57b/scripts/iso-certify.py) fundamentan los mensajes JSON-RPC 2.0. Se separan respuestas por id y eventos por session_id. Se procesan message.delta, message.token, message.complete, message.done, tool.start, approval.request y errores. tools.list devuelve los grupos.
4. Hermes Mobile aplica reconexión con espera exponencial aleatoria y recuperación avanzada según capacidades. Esta implementación solicita reconexión explícita y vuelve a obtener la credencial temporal. No reutiliza tickets, no persiste contraseñas y no muestra errores crudos con URLs privadas.

## Verificación

El APK universal se instaló y abrió en un emulador Android 8.1 x86_64. Se comprobó el recorrido desde el chat hasta Configuración → Integraciones → Hermes Gateway con la integración desactivada. El primer arranque tardó 23,4 segundos sin aceleración de hardware. Falló la consulta de actualizaciones, sin bloquear el uso. En el emulador en inglés aparecen algunos textos en español y un indicador de depuración en chino.

La base original se detuvo en processGithubDebugGoogleServices al faltar app/google-services.json. La rama ChatLLM conserva el complemento cuando se aporta esa configuración y puede compilar sin ella. Con la licencia autorizada se instalaron la plataforma 37.2, las herramientas de compilación, el NDK 28.2.13676358 y CMake 3.22.1. La tarea :app:assembleGithubDebug terminó correctamente en local. Los APK universal, ARM64 y x86_64 están en app/build/outputs/apk/github/debug/. El APK universal entregado como ChatLLM-debug.apk usa firma de depuración v2, verificada con apksigner. También pasó zipalign. aapt2 confirmó ChatLLM, la actividad RouteActivity y el identificador me.rerere.rikkahub.debug.

SHA-256 del APK universal

`2a4f803dfca2a25858d8023e57efc6c804b4485d0c18942509900306cedaf725`

Pasaron 313 pruebas unitarias de :ai:testDebugUnitTest y 5 pruebas de GatewayTest mediante :app:testGithubDebugUnitTest, sin omisiones ni fallos. Se usó MockWebServer para comprobar el protocolo, incluidas autenticación, creación y recuperación de sesiones, datos en streaming, aislamiento y credenciales temporales. No se probó el servidor físico de Termux, el uso de proveedores reales, la coexistencia del chat con un Gateway real ni el intercambio de archivos en un teléfono.

## Reproducción local

JDK 21, Gradle Wrapper del proyecto, pnpm 11 y Android SDK 37.2 con los componentes indicados.

```sh
(cd web-ui && pnpm install --frozen-lockfile)
./gradlew :app:testGithubDebugUnitTest --tests '*GatewayTest'
./gradlew :ai:testDebugUnitTest
./gradlew :app:assembleGithubDebug
```

No se ha publicado código ni binarios en GitHub.

## Inventario de cambios

- README.md
- app/build.gradle.kts
- app/src/github/res/values/strings.xml
- app/src/main/java/me/rerere/rikkahub/RouteActivity.kt
- app/src/main/java/me/rerere/rikkahub/data/datastore/Settings.kt
- app/src/main/java/me/rerere/rikkahub/data/hermes/GatewayConnection.kt
- app/src/main/java/me/rerere/rikkahub/data/hermes/HermesGatewayClient.kt
- app/src/main/java/me/rerere/rikkahub/di/AppModule.kt
- app/src/main/java/me/rerere/rikkahub/di/ViewModelModule.kt
- app/src/main/java/me/rerere/rikkahub/ui/hooks/ColorMode.kt
- app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatVM.kt
- app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ConversationExport.kt
- app/src/main/java/me/rerere/rikkahub/ui/pages/setting/HermesGatewayPage.kt
- app/src/main/java/me/rerere/rikkahub/ui/pages/setting/SettingAboutPage.kt
- app/src/main/java/me/rerere/rikkahub/ui/pages/setting/SettingPage.kt
- app/src/main/java/me/rerere/rikkahub/ui/theme/PresetTheme.kt
- app/src/main/res/drawable/chatllm_foreground.xml
- app/src/main/res/drawable/chatllm_launch.xml
- app/src/main/res/drawable/chatllm_monochrome.xml
- app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml
- app/src/main/res/values-ar/strings.xml
- app/src/main/res/values-de/strings.xml
- app/src/main/res/values-es/chatllm.xml
- app/src/main/res/values-ja/strings.xml
- app/src/main/res/values-ko-rKR/strings.xml
- app/src/main/res/values-night/themes.xml
- app/src/main/res/values-ru/strings.xml
- app/src/main/res/values-th/strings.xml
- app/src/main/res/values-zh-rTW/strings.xml
- app/src/main/res/values-zh/chatllm.xml
- app/src/main/res/values-zh/strings.xml
- app/src/main/res/values/chatllm.xml
- app/src/main/res/values/strings.xml
- app/src/main/res/values/themes.xml
- app/src/test/java/me/rerere/rikkahub/data/hermes/GatewayTest.kt
- docs/CHATLLM.md
- docs/chatllm.svg
