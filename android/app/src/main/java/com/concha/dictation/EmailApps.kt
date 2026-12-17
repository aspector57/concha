package com.concha.dictation

/** Which Android apps count as "email apps" for email mode (app package name -> the name we show). */
object EmailApps {
    private val apps = mapOf(
        "com.google.android.gm" to "Gmail",
        "com.microsoft.office.outlook" to "Outlook",
        "com.samsung.android.email.provider" to "Samsung Email",
        "com.yahoo.mobile.client.android.mail" to "Yahoo Mail",
        "ch.protonmail.android" to "Proton Mail",
        "com.fsck.k9" to "K-9 Mail",
        "com.fsck.k9.material" to "K-9 Mail",
        "net.thunderbird.android" to "Thunderbird",
        "me.bluemail.mail" to "BlueMail"
    )

    /** The friendly name if [packageName] is an email app, otherwise null. */
    fun nameFor(packageName: String?): String? = packageName?.let { apps[it] }
}
