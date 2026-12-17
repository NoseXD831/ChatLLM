package me.rerere.rikkahub.data.ai

import java.sql.Connection
import java.sql.DriverManager
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.providers.openai.OpenAIProvider
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GlobalRecallTest {
    @get:Rule val dir = TemporaryFolder()

    private class Jdbc(val connection: Connection) : RecallSql {
        override fun execute(sql: String, vararg args: String) {
            connection.prepareStatement(sql).use { s ->
                args.forEachIndexed { i, v -> s.setString(i + 1, v) }
                s.execute()
            }
        }
        override fun rows(sql: String, vararg args: String) = connection.prepareStatement(sql).use { s ->
            args.forEachIndexed { i, v -> s.setString(i + 1, v) }
            s.executeQuery().use { r ->
                buildList { while (r.next()) add(List(r.metaData.columnCount) { r.getString(it + 1) }) }
            }
        }
    }

    private fun session(block: (GlobalRecall, Jdbc) -> Unit) {
        DriverManager.getConnection("jdbc:sqlite:${dir.root}/profile.db").use { db ->
            val sql = Jdbc(db)
            sql.execute("PRAGMA foreign_keys=ON")
            sql.execute("CREATE TABLE IF NOT EXISTS ConversationEntity(id TEXT PRIMARY KEY,update_at INTEGER,title TEXT)")
            sql.execute("CREATE TABLE IF NOT EXISTS message_node(conversation_id TEXT)")
            sql.execute("INSERT OR IGNORE INTO ConversationEntity VALUES ('1',1,'Chat 1'),('2',2,'Chat 2')")
            val memory = GlobalRecall(sql)
            memory.open()
            block(memory, sql)
        }
    }
    private val statement = UIMessage.user("Estamos desarrollando el proyecto Nébula, una aplicación para registrar gastos.")
    private val question = UIMessage.user("¿Qué proyecto estábamos desarrollando en el Chat 1? Responde solo con el nombre.")
    private fun reopen(): List<UIMessage> {
        val history = listOf(question)
        var outgoing = history
        session { memory, _ ->
            outgoing = history.withRecall(memory.context("2", history))
            assertFalse(history.toString().contains("Nébula"))
            assertTrue(outgoing.toString().contains(statement.id.toString()))
        }
        return outgoing
    }

    @Test fun restartAndDifferentModels() {
        session { memory, _ -> memory.replace("1", listOf(statement)) }
        repeat(2) { assertTrue(reopen().toString().contains("Nébula")) }
    }

    @Test fun explicitSourceWinsOverMoreRecentProject() = session { memory, sql ->
        sql.execute("INSERT INTO ConversationEntity VALUES ('3',3,'Otro')")
        memory.replace("1", listOf(statement))
        memory.replace("3", listOf(UIMessage.user("Estamos desarrollando el proyecto Aurora.")))
        val result = memory.context("2", listOf(question))
        assertTrue(result.contains("Nébula"))
        assertFalse(result.contains("Aurora"))
        sql.execute("INSERT INTO message_node VALUES ('1')")
        assertTrue("1" in memory.missing())
        assertTrue(memory.context("2", listOf(question)).isBlank())
    }

    @Test fun associationsAcrossSources() = session { memory, sql ->
        sql.execute("INSERT INTO ConversationEntity VALUES ('3',3,'Otro')")
        memory.replace("1", listOf(UIMessage.user("El telescopio se llama Boreal"),
            UIMessage.user("El telescopio Boreal está en Chile")))
        memory.replace("3", listOf(UIMessage.user("Boreal usa un espejo de dos metros")))
        val result = memory.context("2", listOf(UIMessage.user("¿Qué sabes del telescopio?")))
        assertTrue(result.contains("espejo"))
    }

    @Test fun optionalLocalInference() {
        org.junit.Assume.assumeTrue(System.getenv("CHATLLM_INFERENCE") == "1")
        val provider = OpenAIProvider(OkHttpClient.Builder().readTimeout(90, TimeUnit.SECONDS).build())
        fun ask(port: Int, model: String, messages: List<UIMessage>) = runBlocking {
            provider.generateText(
                ProviderSetting.OpenAI(baseUrl = "http://127.0.0.1:$port/v1", apiKey = "local"),
                messages, TextGenerationParams(model = Model(modelId = model), temperature = 0f, maxTokens = 160)
            ).message
        }
        val answer = ask(18761, "qwen2.5", listOf(statement))
        session { memory, _ -> memory.replace("1", listOf(statement, answer)) }
        for ((port, model) in listOf(18761 to "qwen2.5", 18762 to "qwen3")) {
            val text = ask(port, model, reopen()).parts.filterIsInstance<UIMessagePart.Text>().joinToString { it.text }
            println("$model: $text")
            assertTrue(text, text.contains("Nébula", ignoreCase = true))
        }
    }

    @Test fun delegatedTextIsNotUserMemory() = session { memory, _ ->
        memory.replace("1", listOf(statement.copy(isAutomatedTask = true)))
        assertTrue(memory.context("2", listOf(question)).isBlank())
    }

    @Test fun provenanceEditsPrivacyAndDeletion() = session { memory, sql ->
        assertEquals(2, memory.missing().size)
        memory.replace("1", listOf(statement, statement.copy(), UIMessage.system("Proyecto inventado"),
            UIMessage.user("Mi proyecto secreto, password=123"), statement.copy(isSynthetic = true)))
        val query = listOf(UIMessage.user("¿Qué usamos para el presupuesto?"))
        assertTrue(memory.context("1", query).isEmpty())
        val result = memory.context("2", query)
        assertTrue(result.contains("Nébula"))
        assertEquals(1, sql.rows("SELECT * FROM recall_fact").size)
        assertTrue(memory.context("2", listOf(UIMessage.user("¿Mi mascota?"))).isEmpty())
        memory.replace("1", listOf(UIMessage.user("Mi proyecto nuevo es Aurora")))
        assertFalse(memory.context("2", listOf(question)).contains("Nébula"))
        sql.execute("DELETE FROM ConversationEntity WHERE id='1'")
        assertTrue(sql.rows("SELECT * FROM recall_fact").isEmpty())
    }

    @Test fun previousQuestionsAndWorkAfterRestart() {
        val prompt = UIMessage.user("¿Puedes preparar una tabla para el inventario de mi tienda?")
        val reply = UIMessage.assistant("Propuse tres columnas: producto, cantidad y coste.")
        session { memory, _ -> memory.replace("1", listOf(prompt, reply)) }
        session { memory, _ ->
            val query = listOf(UIMessage.user("¿Qué te pedí en el otro chat?"))
            val result = memory.context("2", query)
            assertTrue(result.contains("inventario"))
            assertTrue(result.contains("user_question"))
            assertTrue(result.contains("assistant_reply"))
            assertTrue(result.contains("coste"))
            assertFalse(query.toString().contains("coste"))
            assertTrue(memory.context("2", listOf(UIMessage.user("¿Cómo quedó el inventario?"))).contains("coste"))
        }
    }

    @Test fun renamedChatAfterRestart() {
        session { memory, sql ->
            memory.replace("1", listOf(statement))
            sql.execute("UPDATE ConversationEntity SET title=? WHERE id=?", "Plan de ventas", "1")
            sql.execute("INSERT INTO ConversationEntity VALUES ('3',3,'Otro')")
            memory.replace("3", listOf(UIMessage.user("El proyecto nuevo se llama Aurora")))
        }
        session { memory, _ ->
            val result = memory.context("2", listOf(UIMessage.user("¿Qué hicimos en el chat «Plan de ventas»?")))
            assertTrue(result.contains("Nébula"))
            assertTrue(result.contains("Plan de ventas"))
            assertFalse(result.contains("Aurora"))
            assertFalse(result.contains("Chat 1"))
        }
    }

    @Test fun automaticUpgradePreservesOriginalAndReindexesOnce() {
        DriverManager.getConnection("jdbc:sqlite:${dir.root}/profile.db").use { db ->
            Jdbc(db).execute("CREATE TABLE recall_source(chat TEXT PRIMARY KEY)")
            Jdbc(db).execute("INSERT INTO recall_source VALUES ('1')")
        }
        session { memory, sql ->
            assertTrue("1" in memory.missing())
            assertEquals("1", sql.rows("SELECT chat FROM recall_source").single().single())
            memory.replace("1", listOf(statement))
        }
        session { memory, _ ->
            assertFalse("1" in memory.missing())
            assertTrue(memory.context("2", listOf(question)).contains("Nébula"))
        }
    }

    @Test fun protectCredentialsAndSkipAutomatedReplies() = session { memory, _ ->
        memory.replace("1", listOf(
            UIMessage.user("¿Puedes mirar https://example.com/privado y revisar el presupuesto?"),
            UIMessage.assistant("El presupuesto incluye la compra de materiales."),
            UIMessage.user("Mi password es ejemplo"),
            UIMessage.assistant("El presupuesto incluía ejemplo"),
            statement.copy(isAutomatedTask = true), UIMessage.assistant("El presupuesto delegado")))
        val result = memory.context("2", listOf(UIMessage.user("¿Cuál era el presupuesto?")))
        assertTrue(result.contains("materiales"))
        assertFalse(result.contains("privado"))
        assertFalse(result.contains("ejemplo"))
        assertFalse(result.contains("delegado"))
    }
}
