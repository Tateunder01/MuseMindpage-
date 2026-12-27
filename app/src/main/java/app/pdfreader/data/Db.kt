// Room version policy: every version bump MUST add a Migration. Only v1 may use fallbackToDestructiveMigrationFrom(1).
package app.pdfreader.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "documents")
data class DocumentEntity(
    @PrimaryKey val uri: String,
    val name: String,
    val pageCount: Int,
    val lastPage: Int = 0,
    val lastOffset: Int = 0,
    val favorite: Boolean = false,
    val lastOpened: Long,
)

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents ORDER BY lastOpened DESC")
    fun observeAll(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE uri = :uri")
    suspend fun get(uri: String): DocumentEntity?

    @Upsert
    suspend fun upsert(doc: DocumentEntity)

    @Query("UPDATE documents SET lastPage = :page, lastOffset = :offset WHERE uri = :uri")
    suspend fun updateProgress(uri: String, page: Int, offset: Int)

    @Query("UPDATE documents SET favorite = :fav WHERE uri = :uri")
    suspend fun setFavorite(uri: String, fav: Boolean)

    @Query("DELETE FROM documents WHERE uri = :uri")
    suspend fun delete(uri: String)
}

@Database(
    entities = [DocumentEntity::class, HandoutEntity::class],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao
    abstract fun handoutDao(): HandoutDao
}

/** v3: handouts get a "kind" column so page-range translations can live next to the summaries. */
val READER_MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE handouts ADD COLUMN kind TEXT NOT NULL DEFAULT 'handout'")
    }
}
