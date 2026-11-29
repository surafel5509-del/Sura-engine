package com.suraengine.android.storage

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.suraengine.core.assets.AssetClassifier
import com.suraengine.core.project.SuraProject
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Android Storage Access Framework (SAF) importer for user-selected images, audio,
 * TTF/OTF fonts, 3D models (.obj, .mtl, .g3dj, .g3db), and scripts.
 */
object SafAssetImporter {
    fun importUriIntoProject(context: Context, uri: Uri, project: SuraProject): String? {
        val displayName = queryDisplayName(context, uri) ?: "imported_asset_${System.currentTimeMillis()}"
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._\\-]"), "_")
        val category = AssetClassifier.classify(safeName)
        val relativePath = "${category.defaultFolder}/$safeName"
        val destFile = project.resolve(relativePath)
        Files.createDirectories(destFile.parent)

        context.contentResolver.openInputStream(uri)?.use { input ->
            Files.copy(input, destFile, StandardCopyOption.REPLACE_EXISTING)
            return relativePath
        }
        return null
    }

    fun queryDisplayName(context: Context, uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}
