package net.sitekings.hermeshq.ui

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.chat.ChatSession
import java.io.IOException

/** Write directly to the selected document. Only the request ID enters saved instance state. */
@Composable
internal fun TranscriptSaver(chat: ChatSession, request: ChatSession.ScreenAsk.Export?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var launched by rememberSaveable { mutableStateOf<String?>(null) }
    fun notice(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(request?.file?.mime ?: "application/json")) { uri ->
        val id = launched
        launched = null
        if (request != null && id == request.id) {
            chat.consumeScreenAsk()
            if (uri != null && uri.scheme == "content") {
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
                            stream.bufferedWriter(Charsets.UTF_8).use { it.write(request.file.content) }
                        }
                        notice("Transcript saved.")
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        notice("Couldn’t write the transcript.")
                    }
                }
            } else if (uri != null) notice("Couldn’t write the transcript.")
        }
    }
    LaunchedEffect(request, launched) {
        if (request != null && launched == null) {
            launched = request.id
            try {
                picker.launch(request.file.name)
            } catch (e: ActivityNotFoundException) {
                launched = null
                chat.consumeScreenAsk()
                notice("Couldn’t open the document picker.")
            }
        }
    }
}
