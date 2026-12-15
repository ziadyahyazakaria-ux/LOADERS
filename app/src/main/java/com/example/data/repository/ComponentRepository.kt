package com.example.data.repository

import com.example.data.db.ComponentDao
import com.example.data.db.ComponentInfoEntity
import com.example.data.db.UpdateHistoryEntity
import com.example.domain.model.ComponentRecord
import com.example.domain.model.UpdateHistoryRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class ComponentRepository(private val dao: ComponentDao) {

  val components: Flow<List<ComponentRecord>> = dao.observeComponents().map { list ->
    list.map { it.toDomain() }
  }

  val history: Flow<List<UpdateHistoryRecord>> = dao.observeHistory().map { list ->
    list.map { it.toDomain() }
  }

  suspend fun getAllOnce(): List<ComponentRecord> = dao.getAllOnce().map { it.toDomain() }

  suspend fun getById(id: String): ComponentRecord? = dao.getById(id)?.toDomain()

  suspend fun upsertAll(items: List<ComponentRecord>) = dao.upsertAll(items.map { it.toEntity() })

  suspend fun upsert(item: ComponentRecord) = dao.upsert(item.toEntity())

  suspend fun addHistory(entry: UpdateHistoryRecord) = dao.insertHistory(entry.toEntity())
}

fun ComponentInfoEntity.toDomain(): ComponentRecord = ComponentRecord(
  componentId = componentId,
  displayName = displayName,
  installedVersion = installedVersion,
  latestKnownVersion = latestKnownVersion,
  sourceRepository = sourceRepository,
  releasePageUrl = releasePageUrl,
  lastCheckedAt = lastCheckedAt,
  lastUpdatedAt = lastUpdatedAt,
  updateStatus = updateStatus,
  checksum = checksum,
  componentType = componentType,
  updateStrategy = updateStrategy,
  releaseNotes = releaseNotes,
  updateSizeBytes = updateSizeBytes,
  downloadAssetUrl = downloadAssetUrl,
  canRollback = canRollback,
)

fun ComponentRecord.toEntity(): ComponentInfoEntity = ComponentInfoEntity(
  componentId = componentId,
  displayName = displayName,
  installedVersion = installedVersion,
  latestKnownVersion = latestKnownVersion,
  sourceRepository = sourceRepository,
  releasePageUrl = releasePageUrl,
  lastCheckedAt = lastCheckedAt,
  lastUpdatedAt = lastUpdatedAt,
  updateStatus = updateStatus,
  checksum = checksum,
  componentType = componentType,
  updateStrategy = updateStrategy,
  releaseNotes = releaseNotes,
  updateSizeBytes = updateSizeBytes,
  downloadAssetUrl = downloadAssetUrl,
  canRollback = canRollback,
)

fun UpdateHistoryEntity.toDomain(): UpdateHistoryRecord = UpdateHistoryRecord(
  id = id,
  componentId = componentId,
  componentName = componentName,
  fromVersion = fromVersion,
  toVersion = toVersion,
  sourceUrl = sourceUrl,
  succeeded = succeeded,
  message = message,
  timestamp = timestamp,
)

fun UpdateHistoryRecord.toEntity(): UpdateHistoryEntity = UpdateHistoryEntity(
  id = id,
  componentId = componentId,
  componentName = componentName,
  fromVersion = fromVersion,
  toVersion = toVersion,
  sourceUrl = sourceUrl,
  succeeded = succeeded,
  message = message,
  timestamp = timestamp,
)
