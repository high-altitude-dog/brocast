// Stand-ins for app classes that the plain files reach but simtest can't build (they pull in the whole app). Desktop only.
package org.beachsync.proto

object WarmJob { fun sync(@Suppress("UNUSED_PARAMETER") ctx: android.content.Context) {} }
object TelTrack { fun sample(@Suppress("UNUSED_PARAMETER") src: String, @Suppress("UNUSED_PARAMETER") boot: Long, @Suppress("UNUSED_PARAMETER") srcUtc: Long) {} }
object HoldLearn { fun fix(@Suppress("UNUSED_PARAMETER") src: HoldSource, @Suppress("UNUSED_PARAMETER") boot: Long, @Suppress("UNUSED_PARAMETER") off: Long, @Suppress("UNUSED_PARAMETER") boundNs: Double) {} }
