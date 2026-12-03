package org.fossistant.assistant.features

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import org.fossistant.assistant.R
import org.fossistant.assistant.ui.MainActivity

/**
 * Publishes dynamic Android Direct Share & app shortcuts for user [Project] workspaces so files,
 * links, images, and notes shared from any Android app can land directly inside a Project.
 */
object ProjectShortcutsPublisher {
    const val SHARE_PROJECT_CATEGORY = "org.fossistant.assistant.SHARE_INTO_PROJECT"
    const val SHORTCUT_ID_PREFIX = "project_"

    fun projectIdFromShortcut(shortcutId: String?): String? =
        shortcutId?.takeIf { it.startsWith(SHORTCUT_ID_PREFIX) }?.removePrefix(SHORTCUT_ID_PREFIX)?.takeIf { it.isNotBlank() }

    fun sync(context: Context, projects: List<Project>) {
        runCatching {
            val icon = IconCompat.createWithResource(context, R.drawable.ic_launcher_cosmic_nebula)
            val existingIds = ShortcutManagerCompat.getDynamicShortcuts(context)
                .map { it.id }
                .filter { it.startsWith(SHORTCUT_ID_PREFIX) }
            val desired = projects.take(4).mapIndexed { index, project ->
                val label = project.name.trim().ifBlank { "Project" }.take(28)
                val shortcutId = "$SHORTCUT_ID_PREFIX${project.id}"
                val intent = Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    putExtra(MainActivity.EXTRA_OPEN_PROJECT_ID, project.id)
                }
                ShortcutInfoCompat.Builder(context, shortcutId)
                    .setShortLabel(label)
                    .setLongLabel("Add to $label")
                    .setIcon(icon)
                    .setRank(index)
                    .setLongLived(true)
                    .setCategories(setOf(SHARE_PROJECT_CATEGORY))
                    .setIntent(intent)
                    .build()
            }
            val desiredIds = desired.map { it.id }.toSet()
            val staleIds = existingIds.filterNot { it in desiredIds }
            if (staleIds.isNotEmpty()) {
                ShortcutManagerCompat.removeDynamicShortcuts(context, staleIds)
            }
            desired.forEach { shortcut ->
                ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
            }
        }.onFailure { t ->
            org.fossistant.assistant.util.AppLogger.w("ProjectShortcuts", "Shortcut sync skipped: ${t.message}")
        }
    }
}
