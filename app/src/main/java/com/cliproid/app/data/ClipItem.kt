package com.cliproid.app.data

data class ClipItem(
    val id: Long,
    val content: String,
    val category: ClipCategory,
    val pinned: Boolean,
    val createdAt: Long,
    val updatedAt: Long
)
