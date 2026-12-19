package com.example.mycoursepractice.data

data class Account(val id: String, val account: String, val name: String, val phone: String,
                   val email: String, val avatar: String?, val skills: String, val availability: String,
                   val reminderHours: Int)

object Profile {
    val user get() = Workspace.snapshot.account
    val accountName get() = user.account
    val realName get() = user.name
    val phone get() = user.phone
    val email get() = user.email
    val avatarPath get() = user.avatar
    fun displayName() = user.name.ifBlank { user.account }
    fun initial() = displayName().take(1)
}
