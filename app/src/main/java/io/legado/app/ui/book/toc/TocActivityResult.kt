package io.legado.app.ui.book.toc

import android.app.Activity.RESULT_OK
import android.content.Context
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContract

class TocActivityResult : ActivityResultContract<String, Array<Any>?>() {

    override fun createIntent(context: Context, input: String): Intent {
        return Intent(context, TocActivity::class.java)
            .putExtra("bookUrl", input)
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Array<Any>? {
        if (resultCode == RESULT_OK) {
            intent?.let {
                return arrayOf(
                    it.getIntExtra("index", 0),
                    it.getIntExtra("chapterPos", 0),
                    it.getBooleanExtra("chapterChanged", false),
                    it.getIntExtra("durVolumeIndex", 0),
                    it.getIntExtra("chapterInVolumeIndex", 0),
                    // W3-4.2：书签源坐标（老书签/章节跳转为 -1 ⇒ 走渲染坐标）
                    it.getIntExtra("sourcePos", -1)
                )
            }
        }
        return null
    }
}