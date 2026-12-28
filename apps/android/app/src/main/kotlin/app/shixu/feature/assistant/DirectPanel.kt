package app.shixu.feature.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.shixu.core.ui.components.GlacierChoicePill
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// Kept only for the current account in the assistant ViewModel, never in saved state.
internal class DirectSession {
    var base by mutableStateOf(SCHOOL_URL)
    var key by mutableStateOf("")
    var model by mutableStateOf("GLM")
    var gemini by mutableStateOf(false)
    var draft by mutableStateOf("")
    var turns by mutableStateOf(emptyList<DirectTurn>())
    var editing by mutableStateOf(true)
    var job by mutableStateOf<Job?>(null)
    fun clear() {
        job?.cancel()
        key = ""
        turns = emptyList()
        draft = ""
        editing = true
    }
}

@Composable
internal fun ColumnScope.DirectPanel(session: DirectSession, schedule: () -> Unit) = with(session) {
    var error by remember(session) { mutableStateOf("") }
    var partial by remember(session) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val busy = job != null
    LaunchedEffect(turns.size, partial) {
        if (!editing) scroll.scrollTo(scroll.maxValue)
    }
    fun send(test: Boolean) {
        if (job != null) return
        val messages = (if (test) emptyList() else turns) + DirectTurn("user", if (test) "Reply OK only" else draft.trim())
        error = ""
        val request = try { DirectChat.request(base, model, key, gemini, messages) }
            catch (e: Exception) { error = (e as? DirectFailure)?.message ?: "请检查直连设置"; return }
        job = scope.launch {
            try {
                DirectChat.stream(request, gemini).collect { if (!test) partial = it }
                if (!test) {
                    turns = (messages + DirectTurn("assistant", partial)).takeLast(40)
                    draft = ""
                }
                editing = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = (e as? DirectFailure)?.message ?: "直连失败，请检查网络"
            } finally {
                partial = ""
                job = null
            }
        }
    }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("普通聊天仅在本机保留，最近 5 轮直接发给模型。密钥仅保留在本次助手会话。", style = MaterialTheme.typography.bodySmall)
        if (editing) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("OpenAI 兼容", "Gemini 原生").forEachIndexed { index, label ->
                    GlacierChoicePill(label = label, selected = gemini == (index == 1), enabled = !busy, onClick = {
                        if (gemini != (index == 1)) {
                            clear()
                            gemini = index == 1
                            base = if (gemini) "https://generativelanguage.googleapis.com" else SCHOOL_URL
                            model = if (gemini) "gemini-2.5-flash" else "GLM"
                        }
                    })
                }
            }
            OutlinedTextField(base, { base = it; key = ""; turns = emptyList() }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true, label = { Text("服务地址") })
            OutlinedTextField(model, { model = it; turns = emptyList() }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true, label = { Text("模型名称") })
            OutlinedTextField(key, { key = it; turns = emptyList() }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true, label = { Text("本机 API Key") }, visualTransformation = PasswordVisualTransformation())
            Text("更换配置会清空直连对话。请确认地址后输入密钥。", style = MaterialTheme.typography.bodySmall)
            Button(onClick = { send(true) }, enabled = !busy && key.isNotBlank()) { Text("测试并连接") }
        } else {
            TextButton(onClick = { editing = true }, enabled = !busy) { Text("已连接 · " + model + "  ·  直连设置") }
            Text("开启调度后，时序处理消息和附件并保存对话。本机会把对话、偏好和查询结果发给所选模型。修改日程需确认。", style = MaterialTheme.typography.bodySmall)
            Button(onClick = schedule, enabled = !busy) { Text("开启智能调度") }
            turns.forEach { turn ->
                if (turn.role == "user") Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(turn.content, Modifier.padding(12.dp))
                } else Text(turn.content)
            }
            if (busy) Text(partial.ifBlank { "正在思考…" })
        }
    }
    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
    if (!editing) OutlinedTextField(draft, { draft = it.take(12000) }, Modifier.fillMaxWidth(), enabled = !busy, maxLines = 3, label = { Text("直连消息") })
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = { clear(); error = "" }, enabled = !busy) { Text("清除本机密钥和对话") }
        if (busy) OutlinedButton(onClick = { job?.cancel() }) { Text("停止") }
        else if (!editing) Button(onClick = { send(false) }, enabled = draft.isNotBlank()) { Text("发送") }
    }
}
