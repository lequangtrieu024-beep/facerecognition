package com.example.facerecognition.data

import android.content.Context
import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import com.example.facerecognition.ai.FaceMatcher

/**
 * Sao lưu & khôi phục ngoại tuyến Danh bạ khuôn mặt (tên + vector 128D + ảnh đại diện 96x96)
 * dưới dạng tệp JSON để chuyển nhanh giữa các thiết bị (điện thoại <-> XVN <-> Emulator).
 */
object GalleryBackupManager {
    private const val BACKUP_SCHEMA_VERSION = 1

    fun serializeToJson(
        persons: List<PersonEntity>,
        base64Encoder: (ByteArray) -> String = { Base64.encodeToString(it, Base64.NO_WRAP) },
    ): String {
        val root = JSONObject()
        root.put("schemaVersion", BACKUP_SCHEMA_VERSION)
        root.put("exportedAtMs", System.currentTimeMillis())

        val arr = JSONArray()
        for (p in persons) {
            val templates = EmbeddingConverter.toTemplates(p.embedding)
            if (templates.isEmpty()) continue
            val item = JSONObject()
            item.put("name", p.name)
            item.put("sampleCount", templates.size)

            val templatesJson = JSONArray()
            for (vec in templates) {
                val vecJson = JSONArray()
                for (v in vec) {
                    vecJson.put(v.toDouble())
                }
                templatesJson.put(vecJson)
            }
            item.put("templates", templatesJson)
            if (p.avatarJpeg != null && p.avatarJpeg.isNotEmpty()) {
                item.put("avatarBase64", base64Encoder(p.avatarJpeg))
            }
            arr.put(item)
        }
        root.put("persons", arr)
        return root.toString(2)
    }

    fun deserializeFromJson(
        jsonText: String,
        base64Decoder: (String) -> ByteArray = { Base64.decode(it, Base64.DEFAULT) },
    ): List<PersonEntity> {
        val root = JSONObject(jsonText)
        val arr = root.optJSONArray("persons") ?: return emptyList()
        val restored = ArrayList<PersonEntity>(arr.length())

        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val name = item.optString("name", "").trim()
            if (name.isEmpty()) continue

            val templatesJson = item.optJSONArray("templates") ?: continue
            val vectors = ArrayList<FloatArray>(templatesJson.length())
            for (t in 0 until templatesJson.length()) {
                val vecJson = templatesJson.optJSONArray(t) ?: continue
                if (vecJson.length() != EmbeddingConverter.EMBEDDING_DIM) continue
                val raw = FloatArray(vecJson.length()) { idx -> vecJson.optDouble(idx, 0.0).toFloat() }
                vectors.add(FaceMatcher.l2Normalize(raw))
            }
            if (vectors.isEmpty()) continue

            val avatarB64 = item.optString("avatarBase64", "")
            val avatarBytes = if (avatarB64.isNotEmpty()) {
                runCatching { base64Decoder(avatarB64) }.getOrNull()
            } else {
                null
            }

            restored.add(
                PersonEntity(
                    name = name,
                    embedding = EmbeddingConverter.toByteArrayList(vectors),
                    sampleCount = vectors.size,
                    avatarJpeg = avatarBytes,
                )
            )
        }
        return restored
    }

    fun writeBackupToUri(context: Context, uri: Uri, persons: List<PersonEntity>): Int {
        val json = serializeToJson(persons)
        context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { writer ->
            writer.write(json)
        } ?: error("Không thể mở tệp đích để ghi sao lưu.")
        return persons.size
    }

    fun readBackupFromUri(context: Context, uri: Uri): List<PersonEntity> {
        val json = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
            it.readText()
        } ?: error("Không thể đọc tệp sao lưu.")
        return deserializeFromJson(json)
    }

    /**
     * Gộp thêm các mẫu embedding mới vào hồ sơ người dùng hiện có (chống trùng quá sát > 0.995,
     * giới hạn tối đa 15 mẫu/người để so khớp vẫn siêu nhanh).
     */
    fun mergeNewSamples(
        existing: PersonEntity,
        newSamples: List<FloatArray>,
        newAvatarJpeg: ByteArray? = null,
        maxTemplatesPerPerson: Int = 15,
    ): PersonEntity {
        val current = EmbeddingConverter.toTemplates(existing.embedding).toMutableList()
        for (sample in newSamples) {
            if (sample.size != EmbeddingConverter.EMBEDDING_DIM) continue
            val norm = FaceMatcher.l2Normalize(sample)
            val isNearExactDup = current.any { FaceMatcher.cosineSimilarity(it, norm) > 0.995f }
            if (!isNearExactDup && current.size < maxTemplatesPerPerson) {
                current.add(norm)
            }
        }
        return existing.copy(
            embedding = EmbeddingConverter.toByteArrayList(current),
            sampleCount = current.size,
            avatarJpeg = existing.avatarJpeg ?: newAvatarJpeg,
        )
    }
}
