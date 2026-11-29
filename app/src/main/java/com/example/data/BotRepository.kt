package com.example.data

import android.content.Context
import com.example.R
import com.example.model.BotLogEntry
import com.example.model.BotStatus
import com.example.model.LogLevel
import com.example.model.LogSource
import com.example.model.TelegramBot
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class BotRepository(
  private val db: FirebaseFirestore,
  private val auth: FirebaseAuth = Firebase.auth,
) {
  constructor(context: Context) : this(
    FirebaseFirestore.getInstance(
      context.applicationContext.getString(R.string.firestore_database_id)
    )
  )

  private fun requireUserId(): String =
    auth.currentUser?.uid
      ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

  fun observeBots(userId: String): Flow<List<TelegramBot>> = flow {
    if (userId.isBlank() || auth.currentUser?.uid != userId) {
      emit(emptyList())
      return@flow
    }
    val path = "users/$userId/bots"
    emitAll(
      db.collection("users")
        .document(userId)
        .collection("bots")
        .orderBy("updatedAt", Query.Direction.DESCENDING)
        .snapshots()
        .map { snapshot ->
          snapshot.toObjects(TelegramBot::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        }
        .catch { error ->
          val firestoreError =
            generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
          if (firestoreError == null && error is CancellationException) throw error
          val exceptionToLog = firestoreError ?: (error as? Exception)
          if (exceptionToLog != null && auth.currentUser?.uid == userId) {
            handleFirestoreError(exceptionToLog, OperationType.LIST, path)
          }
          throw error
        }
    )
  }

  fun observeBot(userId: String, botId: String): Flow<TelegramBot?> = flow {
    if (userId.isBlank() || botId.isBlank() || auth.currentUser?.uid != userId) {
      emit(null)
      return@flow
    }
    val path = "users/$userId/bots/$botId"
    emitAll(
      db.collection("users")
        .document(userId)
        .collection("bots")
        .document(botId)
        .snapshots()
        .map { snapshot ->
          if (snapshot.exists()) {
            snapshot.toObject(TelegramBot::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          } else {
            null
          }
        }
        .catch { error ->
          val firestoreError =
            generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
          if (firestoreError == null && error is CancellationException) throw error
          val exceptionToLog = firestoreError ?: (error as? Exception)
          if (exceptionToLog != null && auth.currentUser?.uid == userId) {
            handleFirestoreError(exceptionToLog, OperationType.GET, path)
          }
          throw error
        }
    )
  }

  fun observeLogs(userId: String, botId: String): Flow<List<BotLogEntry>> = flow {
    if (userId.isBlank() || botId.isBlank() || auth.currentUser?.uid != userId) {
      emit(emptyList())
      return@flow
    }
    val path = "users/$userId/bots/$botId/logs"
    emitAll(
      db.collection("users")
        .document(userId)
        .collection("bots")
        .document(botId)
        .collection("logs")
        .orderBy("createdAt", Query.Direction.DESCENDING)
        .limit(100)
        .snapshots()
        .map { snapshot ->
          snapshot.toObjects(BotLogEntry::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        }
        .catch { error ->
          val firestoreError =
            generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
          if (firestoreError == null && error is CancellationException) throw error
          val exceptionToLog = firestoreError ?: (error as? Exception)
          if (exceptionToLog != null && auth.currentUser?.uid == userId) {
            handleFirestoreError(exceptionToLog, OperationType.LIST, path)
          }
          throw error
        }
    )
  }

  suspend fun createBot(
    userId: String,
    name: String,
    username: String,
    description: String,
    botToken: String,
    pythonScript: String,
    templateId: String,
  ): Result<String> {
    var docPath = "users/$userId/bots"
    return try {
      val uid = requireUserId()
      check(uid == userId) { "Signed-in user mismatch" }
      val cleanName = name.trim().take(60)
      require(cleanName.isNotEmpty()) { "Bot name is required" }
      val cleanScript = pythonScript.take(50000)
      require(cleanScript.isNotBlank()) { "Python script cannot be empty" }

      val docRef = db.collection("users").document(uid).collection("bots").document()
      docPath = docRef.path
      val payload =
        mapOf(
          "userId" to uid,
          "name" to cleanName,
          "username" to username.trim().removePrefix("@").take(64),
          "description" to description.trim().take(300),
          "botToken" to botToken.trim().take(120),
          "pythonScript" to cleanScript,
          "status" to BotStatus.OFFLINE.name,
          "templateId" to templateId.trim().take(50).ifBlank { "custom" },
          "uptimeSeconds" to 0L,
          "messagesHandled" to 0L,
          "errorCount" to 0L,
          "lastError" to "",
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp(),
        )
      docRef.set(payload).await()
      Result.success(docRef.id)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, docPath)
      Result.failure(e)
    }
  }

  suspend fun updateBotConfig(
    userId: String,
    botId: String,
    name: String,
    username: String,
    description: String,
    botToken: String,
    pythonScript: String,
    templateId: String,
  ): Result<Unit> {
    val docPath = "users/$userId/bots/$botId"
    return try {
      val uid = requireUserId()
      check(uid == userId) { "Signed-in user mismatch" }
      require(botId.isNotBlank()) { "Bot ID cannot be blank" }
      val cleanName = name.trim().take(60)
      require(cleanName.isNotEmpty()) { "Bot name is required" }
      val cleanScript = pythonScript.take(50000)
      require(cleanScript.isNotBlank()) { "Python script cannot be empty" }

      db.collection("users")
        .document(uid)
        .collection("bots")
        .document(botId)
        .update(
          mapOf(
            "name" to cleanName,
            "username" to username.trim().removePrefix("@").take(64),
            "description" to description.trim().take(300),
            "botToken" to botToken.trim().take(120),
            "pythonScript" to cleanScript,
            "templateId" to templateId.trim().take(50).ifBlank { "custom" },
            "updatedAt" to FieldValue.serverTimestamp(),
          )
        )
        .await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, docPath)
      Result.failure(e)
    }
  }

  suspend fun updateBotRuntime(
    userId: String,
    botId: String,
    status: BotStatus,
    username: String? = null,
    uptimeSeconds: Long? = null,
    messagesHandled: Long? = null,
    errorCount: Long? = null,
    lastError: String? = null,
    recordHeartbeat: Boolean = false,
  ): Result<Unit> {
    val docPath = "users/$userId/bots/$botId"
    return try {
      val uid = requireUserId()
      check(uid == userId) { "Signed-in user mismatch" }
      require(botId.isNotBlank()) { "Bot ID cannot be blank" }

      val updates = mutableMapOf<String, Any>(
        "status" to status.name,
        "updatedAt" to FieldValue.serverTimestamp(),
      )
      if (username != null) updates["username"] = username.trim().removePrefix("@").take(64)
      if (uptimeSeconds != null) updates["uptimeSeconds"] = uptimeSeconds.coerceAtLeast(0L)
      if (messagesHandled != null) updates["messagesHandled"] = messagesHandled.coerceAtLeast(0L)
      if (errorCount != null) updates["errorCount"] = errorCount.coerceAtLeast(0L)
      if (lastError != null) updates["lastError"] = lastError.take(500)
      if (recordHeartbeat) updates["lastHeartbeatAt"] = FieldValue.serverTimestamp()

      db.collection("users")
        .document(uid)
        .collection("bots")
        .document(botId)
        .update(updates)
        .await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, docPath)
      Result.failure(e)
    }
  }

  suspend fun appendLog(
    userId: String,
    botId: String,
    level: LogLevel,
    source: LogSource,
    message: String,
  ): Result<Unit> {
    val colPath = "users/$userId/bots/$botId/logs"
    return try {
      val uid = requireUserId()
      check(uid == userId) { "Signed-in user mismatch" }
      require(botId.isNotBlank()) { "Bot ID cannot be blank" }
      val cleanMsg = message.trim().take(1000).ifBlank { "(empty log)" }
      val logRef =
        db.collection("users")
          .document(uid)
          .collection("bots")
          .document(botId)
          .collection("logs")
          .document()
      logRef
        .set(
          mapOf(
            "userId" to uid,
            "botId" to botId,
            "level" to level.name,
            "source" to source.name,
            "message" to cleanMsg,
            "createdAt" to FieldValue.serverTimestamp(),
          )
        )
        .await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, colPath)
      Result.failure(e)
    }
  }

  suspend fun clearLogs(userId: String, botId: String): Result<Unit> {
    val colPath = "users/$userId/bots/$botId/logs"
    return try {
      val uid = requireUserId()
      check(uid == userId) { "Signed-in user mismatch" }
      val logsRef =
        db.collection("users").document(uid).collection("bots").document(botId).collection("logs")
      val snapshot = logsRef.limit(200).get().await()
      if (!snapshot.isEmpty) {
        val batch = db.batch()
        snapshot.documents.forEach { batch.delete(it.reference) }
        batch.commit().await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.DELETE, colPath)
      Result.failure(e)
    }
  }

  suspend fun deleteBot(userId: String, botId: String): Result<Unit> {
    val docPath = "users/$userId/bots/$botId"
    return try {
      val uid = requireUserId()
      check(uid == userId) { "Signed-in user mismatch" }
      clearLogs(uid, botId)
      db.collection("users").document(uid).collection("bots").document(botId).delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.DELETE, docPath)
      Result.failure(e)
    }
  }
}
