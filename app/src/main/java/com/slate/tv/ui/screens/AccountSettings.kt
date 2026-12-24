package com.slate.tv.ui.screens

/**
 * What the "Account and TVs" settings section needs from accounts, limits and sync. Nothing implements
 * it in the app yet, so the section stays hidden: [SettingsScreen] shows it only when given one.
 */
interface AccountSettings {
    /** Null when signed out. */
    val email: String?
    val planName: String
    /** "3 of 5 TVs". */
    val tvLimit: Int
    val tvs: List<LinkedTv>
    val syncStatus: String

    fun signIn()
    fun signOut()
    fun removeTv(id: String)
}

data class LinkedTv(val id: String, val name: String, val lastSeen: String, val isThisTv: Boolean)

/** Preview data for laying the section out. */
object PreviewAccountSettings : AccountSettings {
    override val email: String = "you@example.com"
    override val planName = "Household"
    override val tvLimit = 5
    override val tvs = listOf(
        LinkedTv("1", "Living room", "Now", isThisTv = true),
        LinkedTv("2", "Bedroom", "Yesterday", isThisTv = false),
    )
    override val syncStatus = "Up to date"

    override fun signIn() = Unit
    override fun signOut() = Unit
    override fun removeTv(id: String) = Unit
}
