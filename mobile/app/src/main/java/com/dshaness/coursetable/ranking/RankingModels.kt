package com.dshaness.coursetable.ranking

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class RankingReport(
    @SerialName("student_id") val studentId: String,
    val batches: List<RankingBatch> = emptyList(),
    val warning: AcademicWarning? = null,
)

@Serializable
data class RankingBatch(
    @SerialName("batch_id") val id: Int,
    @SerialName("batch_name") val name: String,
    @SerialName("uploaded_at") val uploadedAt: String = "",
    @SerialName("class_info") val classInfo: RankingClassInfo = RankingClassInfo(),
    @SerialName("class_name") val className: String? = null,
    @SerialName("class_total") val classTotal: Int? = null,
    @SerialName("weighted_class_rank") val weightedClassRank: Int? = null,
    @SerialName("gpa_class_rank") val gpaClassRank: Int? = null,
    @SerialName("weighted_rank") val weightedRank: Int,
    @SerialName("gpa_rank") val gpaRank: Int,
    @SerialName("weighted_score") val weightedScore: Double,
    val gpa: Double,
    @SerialName("major_total") val majorTotal: Int,
    val stats: RankingStats = RankingStats(),
)

@Serializable
data class RankingClassInfo(val enabled: Boolean = false, val status: String = "missing", val notes: List<String> = emptyList())

@Serializable
data class RankingStats(
    @SerialName("major_avg") val majorAverage: Double? = null,
    @SerialName("class_avgs") val classAverages: List<ClassAverage> = emptyList(),
)

@Serializable
data class ClassAverage(
    @SerialName("class_name") val name: String,
    val avg: Double,
    val count: Int,
    @SerialName("is_mine") val isMine: Boolean = false,
)

@Serializable
data class AcademicWarning(val status: String, val publication: WarningPublication? = null, val record: WarningRecord? = null)

@Serializable
data class WarningPublication(val name: String, @SerialName("published_at") val publishedAt: String = "")

@Serializable
data class WarningRecord(@SerialName("failed_credits") val failedCredits: Double, @SerialName("warning_level") val level: String)

data class RankingState(
    val report: RankingReport? = null,
    val updatedAt: Long = 0,
    val busy: Boolean = false,
    val error: String = "",
    val needsLogin: Boolean = false,
)
