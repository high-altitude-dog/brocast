// Stand-ins for app classes that the plain files reach but simtest can't build (they pull in the whole app). Desktop only.
package org.beachsync.proto

object WarmJob { fun sync(@Suppress("UNUSED_PARAMETER") ctx: android.content.Context) {} }
