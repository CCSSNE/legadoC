package io.legado.app.ui.book.read.page.entities

/**
 * 阅读页悬浮角色标注（红字）。由 AI 分镜的对话 speaker 映射到正文左引号位置。
 * 只作为绘制/点击的投影，不写回分镜本身。
 */
data class RoleAnnotation(
    val name: String,
    val gender: String = "",
    val age: String = "",
    val characterId: Long = 0L,
    val castRoleId: Long = 0L,
    val labelStart: Float = 0f,
    val labelEnd: Float = 0f
)
