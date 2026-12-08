package com.example.domain.model

data class ProjectFile(
    val id: String,
    val projectId: String,
    val fileName: String,
    val relativePath: String,
    val language: String,
    val sizeBytes: Long,
    val content: String,
    val addedAt: Long = System.currentTimeMillis()
)

data class ProjectWorkspace(
    val id: String,
    val name: String,
    val description: String,
    val primaryLanguage: String,
    val systemInstructions: String,
    val files: List<ProjectFile> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
    val createdAt: Long = System.currentTimeMillis()
)
