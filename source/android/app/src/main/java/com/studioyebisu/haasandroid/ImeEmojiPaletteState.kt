package com.studioyebisu.haasandroid

internal class ImeEmojiPaletteState(
    private val categories: List<ImeEmojiCategory> = ImeEmojiCatalog.categories,
) {
    init {
        require(categories.isNotEmpty()) { "Emoji catalog must not be empty" }
    }

    var isOpen: Boolean = false
        private set

    var selectedCategoryId: ImeEmojiCategoryId = categories.first().id
        private set

    val selectedCategory: ImeEmojiCategory
        get() = categories.first { it.id == selectedCategoryId }

    fun toggle(canEdit: Boolean): Boolean {
        if (!canEdit) {
            isOpen = false
            return false
        }
        isOpen = !isOpen
        return isOpen
    }

    fun open(canEdit: Boolean): Boolean {
        if (!canEdit) {
            isOpen = false
            return false
        }
        isOpen = true
        return true
    }

    fun close(): Boolean {
        if (!isOpen) return false
        isOpen = false
        return true
    }

    fun selectCategory(id: ImeEmojiCategoryId): Boolean {
        if (categories.none { it.id == id }) return false
        val changed = selectedCategoryId != id
        selectedCategoryId = id
        return changed
    }

    fun syncAvailability(canEdit: Boolean): Boolean {
        if (!canEdit && isOpen) {
            isOpen = false
            return true
        }
        return false
    }

    fun canCommitEmoji(canEdit: Boolean, emoji: String): Boolean =
        isOpen && canEdit && emoji.isNotEmpty()
}

internal fun emojiGridColumns(availableWidthDp: Int, minCellDp: Int = 46): Int {
    if (availableWidthDp <= 0 || minCellDp <= 0) return 6
    return (availableWidthDp / minCellDp).coerceIn(5, 10)
}
