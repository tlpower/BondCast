package home.bondcast

import android.content.Context
import android.view.Surface

internal fun createMirror(@Suppress("UNUSED_PARAMETER") context: Context, surface: Surface, events: MirrorEvents): MirrorSession =
    events.local(surface)
