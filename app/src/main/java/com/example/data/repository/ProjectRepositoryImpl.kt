package com.example.data.repository

import com.example.data.local.db.ProjectDao
import com.example.data.local.db.ProjectEntity
import com.example.data.local.db.ProjectFileEntity
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectWorkspace
import com.example.domain.repository.ProjectRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProjectRepositoryImpl @Inject constructor(
    private val projectDao: ProjectDao
) : ProjectRepository {

    override fun observeProjects(): Flow<List<ProjectWorkspace>> =
        combine(
            projectDao.observeProjects(),
            projectDao.observeAllProjectFiles()
        ) { projects, files ->
            val filesByProject = files.groupBy { it.projectId }
            projects.map { entity ->
                entity.toDomain(filesByProject[entity.id].orEmpty().map { it.toDomain() })
            }
        }

    override fun observeProject(projectId: String): Flow<ProjectWorkspace?> =
        combine(
            projectDao.observeProject(projectId),
            projectDao.observeFilesForProject(projectId)
        ) { entity, files ->
            entity?.toDomain(files.map { it.toDomain() })
        }

    override suspend fun createProject(
        name: String,
        description: String,
        primaryLanguage: String,
        systemInstructions: String
    ): ProjectWorkspace {
        val now = System.currentTimeMillis()
        val entity = ProjectEntity(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { "Untitled Project" },
            description = description.trim(),
            primaryLanguage = primaryLanguage.trim().ifBlank { "Kotlin" },
            systemInstructions = systemInstructions.trim(),
            updatedAt = now,
            createdAt = now
        )
        projectDao.insertProject(entity)
        return entity.toDomain(emptyList())
    }

    override suspend fun updateProject(project: ProjectWorkspace) {
        projectDao.updateProject(
            ProjectEntity(
                id = project.id,
                name = project.name.trim(),
                description = project.description.trim(),
                primaryLanguage = project.primaryLanguage.trim(),
                systemInstructions = project.systemInstructions.trim(),
                updatedAt = System.currentTimeMillis(),
                createdAt = project.createdAt
            )
        )
    }

    override suspend fun deleteProject(projectId: String) {
        projectDao.deleteProject(projectId)
    }

    override suspend fun addFilesToProject(projectId: String, files: List<ProjectFile>) {
        if (files.isEmpty()) return
        val entities = files.map { f ->
            ProjectFileEntity(
                id = f.id,
                projectId = projectId,
                fileName = f.fileName,
                relativePath = f.relativePath,
                language = f.language,
                sizeBytes = f.sizeBytes,
                content = f.content,
                addedAt = f.addedAt
            )
        }
        projectDao.insertFiles(entities)
        projectDao.touchProject(projectId, System.currentTimeMillis())
    }

    override suspend fun removeFileFromProject(fileId: String) {
        projectDao.deleteFile(fileId)
    }

    private fun ProjectEntity.toDomain(files: List<ProjectFile>): ProjectWorkspace = ProjectWorkspace(
        id = id,
        name = name,
        description = description,
        primaryLanguage = primaryLanguage,
        systemInstructions = systemInstructions,
        files = files,
        updatedAt = updatedAt,
        createdAt = createdAt
    )

    private fun ProjectFileEntity.toDomain(): ProjectFile = ProjectFile(
        id = id,
        projectId = projectId,
        fileName = fileName,
        relativePath = relativePath,
        language = language,
        sizeBytes = sizeBytes,
        content = content,
        addedAt = addedAt
    )
}
