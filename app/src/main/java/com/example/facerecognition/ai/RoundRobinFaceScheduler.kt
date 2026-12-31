package com.example.facerecognition.ai

data class ScheduledTrackCandidate(
    val trackId: Int,
    val needsUrgentInference: Boolean,
    val needsPeriodicRefresh: Boolean,
    val framesSinceLastHeavy: Int,
    val faceArea: Float,
)

/**
 * Bộ lập lịch suy luận nặng (MiniFASNet + SFace) theo kiểu Round-Robin có ưu tiên:
 * - Mỗi frame chỉ chạy tối đa 1 khuôn mặt nặng (budget = 1) để giữ FPS không bị tụt theo số người.
 * - Ưu tiên 1: Khuôn mặt mới vào khung hình / chưa chốt được ID ổn định / dịch chuyển mạnh.
 *   Nếu nhiều mặt cùng cần gấp, chọn mặt đã chờ lâu nhất (bằng nhau thì chọn mặt lớn hơn).
 * - Ưu tiên 2: Làm mới định kỳ xoay vòng Round-Robin theo `trackId` để tất cả mọi người trong khung
 *   đều được cập nhật đều đặn mà không dồn tải vào cùng 1 frame.
 */
class RoundRobinFaceScheduler {
    private var lastRefreshedTrackId: Int = -1

    fun selectTrackForFrame(candidates: List<ScheduledTrackCandidate>): Int? {
        if (candidates.isEmpty()) return null

        // 1. Ưu tiên khuôn mặt mới / chưa có ID ổn định
        val urgent = candidates.filter { it.needsUrgentInference }
        if (urgent.isNotEmpty()) {
            val chosen = urgent.maxWith(
                compareBy<ScheduledTrackCandidate> { it.framesSinceLastHeavy }
                    .thenBy { it.faceArea }
            )
            lastRefreshedTrackId = chosen.trackId
            return chosen.trackId
        }

        // 2. Xoay vòng Round-Robin cho các khuôn mặt đến hạn làm mới định kỳ
        val due = candidates.filter { it.needsPeriodicRefresh }.sortedBy { it.trackId }
        if (due.isEmpty()) return null

        val next = due.firstOrNull { it.trackId > lastRefreshedTrackId } ?: due.first()
        lastRefreshedTrackId = next.trackId
        return next.trackId
    }

    fun reset() {
        lastRefreshedTrackId = -1
    }
}
