// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream

object Documents {
    fun read(context: Context, uri: Uri, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        requireNotNull(context.contentResolver.openInputStream(uri)).use { stream ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = stream.read(buffer)
                if (count <= 0) break
                require(output.size() + count <= limit)
                output.write(buffer, 0, count)
            }
        }
        return output.toByteArray()
    }

    fun write(context: Context, uri: Uri, text: String) {
        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(text) }
    }
}
