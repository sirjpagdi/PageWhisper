package com.pagewhisper.app.ui

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pagewhisper.app.data.Repo
import com.pagewhisper.app.text.ChapterList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How far a novel has been read: [current] is the number of the chapter bookmarked (0 if unknown), [total] the chapters in its list. */
internal class Prog(val current: Int, val total: Int) {
    val fraction: Float get() = if (total > 0 && current > 0) (current.toFloat() / total).coerceIn(0f, 1f) else 0f
    val label: String get() = when {
        total <= 0 -> ""
        current > 0 -> "CH %,d/%,d".format(current, total)
        else -> "%,d chapters".format(total)
    }
}

/** Where chapter [url] stands in the chapter list of novel [novelId]. Updates when the list or the bookmark changes. */
@Composable
internal fun rememberProgress(novelId: String, url: String): Prog {
    val tocVersion by Repo.tocVersion.collectAsStateWithLifecycle()
    return remember(novelId, url, tocVersion) {
        val items = if (novelId.isEmpty()) emptyList() else Repo.tocItems(novelId)
        if (items.isEmpty()) Prog(0, 0) else Prog(ChapterList.indexOf(items, url) + 1, items.size)
    }
}

/** The saved cover of novel [novelId], or null. Updates when the cover changes. */
@Composable
internal fun rememberCover(novelId: String): ImageBitmap? {
    val coverVersion by Repo.coverVersion.collectAsStateWithLifecycle()
    val cover by produceState<ImageBitmap?>(null, novelId, coverVersion) {
        value = withContext(Dispatchers.IO) { Repo.coverFile(novelId).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() } }
    }
    return cover
}
