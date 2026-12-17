# ChatLLM con Ollama local

En Termux, instala el [paquete Ollama](https://github.com/termux/termux-packages/tree/master/packages/ollama) e inicia el servicio en el teléfono.

```sh
pkg install ollama
OLLAMA_HOST=127.0.0.1:11434 OLLAMA_NO_CLOUD=1 ollama serve
```

En ChatLLM abre **Configuración → Proveedores → Ollama**. Introduce una etiqueta de la [biblioteca oficial](https://ollama.com/library) como `smollm2:135m` y pulsa **Descargar**. El porcentaje corresponde a la capa actual. Si ya descargaste modelos, pulsa **Sincronizar instalados**.

Elige el modelo de **Ollama · Local** en el selector del chat. La descarga necesita Internet. Los pesos se guardan en Termux. Para conversar sin conexión deja el servicio activo. Si Android cierra Termux, vuelve a ejecutar el comando de inicio. Las herramientas web y los proveedores externos siguen requiriendo conexión. La selección es manual.

El gestor utiliza [pull](https://docs.ollama.com/api/pull), [tags](https://docs.ollama.com/api/tags) y show en la dirección local. Solo admite nombres simples de biblioteca con etiqueta opcional y modelos que anuncien completion. El chat usa la [compatibilidad OpenAI de Ollama](https://docs.ollama.com/api/openai-compatibility).

Para repetir la prueba real con Ollama activo, ejecuta en el entorno de compilación Android con Internet y espacio para el modelo de prueba

```sh
CHATLLM_OLLAMA_TEST=1 bash gradlew :app:testPlayDebugUnitTest --tests '*OllamaLocalTest'
```
