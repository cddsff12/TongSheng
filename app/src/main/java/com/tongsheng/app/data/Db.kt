package com.tongsheng.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.tongsheng.app.pipeline.Lang
import com.tongsheng.app.pipeline.Speaker
import com.tongsheng.app.pipeline.Utterance
import kotlinx.coroutines.flow.Flow

/**
 * 历史记录实体。
 *
 * 刻意**只存文本不存音频**：一是占空间，二是录了对方声音再留档，隐私风险太高。
 * 用户真正会回头看的是「当时那句话是怎么翻的」，不是听回放。
 */
@Entity(tableName = "utterance")
data class UtteranceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val speaker: String,
    val sourceText: String,
    val translatedText: String,
    val fromLang: String,
    val toLang: String,
    val timestamp: Long,
) {
    fun toModel(): Utterance = Utterance(
        id = id,
        speaker = if (speaker == Speaker.ME.name) Speaker.ME else Speaker.OTHER,
        sourceText = sourceText,
        translatedText = translatedText,
        from = if (fromLang == Lang.ZH.code) Lang.ZH else Lang.EN,
        to = if (toLang == Lang.ZH.code) Lang.ZH else Lang.EN,
        timestamp = timestamp,
    )

    companion object {
        fun from(u: Utterance): UtteranceEntity = UtteranceEntity(
            speaker = u.speaker.name,
            sourceText = u.sourceText,
            translatedText = u.translatedText,
            fromLang = u.from.code,
            toLang = u.to.code,
            timestamp = u.timestamp,
        )
    }
}

@Dao
interface UtteranceDao {

    /** 历史页：新→旧 */
    @Query("SELECT * FROM utterance ORDER BY timestamp DESC LIMIT 500")
    fun observeRecent(): Flow<List<UtteranceEntity>>

    @Insert
    suspend fun insert(e: UtteranceEntity): Long

    @Query("DELETE FROM utterance")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM utterance")
    suspend fun count(): Int
}

@Database(
    entities = [UtteranceEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun utteranceDao(): UtteranceDao
}

object Db {
    @Volatile
    private var instance: AppDatabase? = null

    fun get(context: Context): AppDatabase =
        instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "tongsheng.db"
            )
                // 这个 App 的历史数据不金贵，版本升级直接重建，省掉写 Migration 的麻烦
                .fallbackToDestructiveMigration()
                .build()
                .also { instance = it }
        }
}
