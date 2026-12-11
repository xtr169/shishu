package cn.shishu.core

import kotlinx.serialization.Serializable

@Serializable enum class Place(val label: String) {
    HOME("首页"), LIBRARY("题库"), KNOWLEDGE("知识"), REVIEW("复习"), PROGRESS("整理进度"), SETTINGS("设置"),
    ITEM("学习资料"), SOURCE("原始来源"), RECEIPT("收录回执"), NODE("知识详情"), PROPOSAL("目录建议"), HISTORY("目录历史"), DIALOGUE("逐项核对"),
    CHAT("学习助手"), CAPTURE("收录"), CROP("裁剪图片"), MEMORY("学习记忆"), DATA("数据与备份"), REMOVED("资料已移除"), REVISION("修订");
    companion object { val roots = listOf(HOME, LIBRARY, KNOWLEDGE, REVIEW, PROGRESS, SETTINGS) }
}
@Serializable data class Address(val place: Place, val id: String? = null)
@Serializable data class ImportTicket(val token: String, val session: String, val itemId: String, val camera: Boolean, val fromEditor: Boolean)
@Serializable data class LibraryLocation(val criteria: SearchFilter = SearchFilter(), val days: Int = 0, val first: Int = 0, val offset: Int = 0) {
    fun search(time: Long) = if(days==0) criteria else criteria.copy(since=time-days*86_400_000L)
}
@Serializable data class StudyNavState(val root: Place = Place.HOME, val stack: List<Address> = emptyList(), val drawer: Boolean = false,
    val ticket: ImportTicket? = null, val notices: List<String> = emptyList(), val deferred: Boolean = false, val library: LibraryLocation = LibraryLocation()) {
    val current get() = stack.lastOrNull() ?: Address(root)
    val protected get() = current.place in setOf(Place.CAPTURE, Place.CROP) || ticket != null
    fun search(criteria: SearchFilter, days: Int): StudyNavState = if(current.place!=Place.LIBRARY || criteria==library.criteria && days==library.days) this else copy(library=LibraryLocation(criteria,days))
    fun anchor(criteria: SearchFilter, days: Int, first: Int, offset: Int): StudyNavState = if(current.place!=Place.LIBRARY || criteria!=library.criteria || days!=library.days) this else copy(library=library.copy(first=first,offset=offset))
    fun menu(open: Boolean) = copy(drawer = open && stack.isEmpty() && !protected)
    fun select(place: Place) = if (protected || place !in Place.roots) this else copy(root = place, stack = emptyList(), drawer = false)
    fun push(place: Place, id: String? = null): StudyNavState {
        val address = Address(place, id)
        return if (address == current) this else copy(stack = stack + address, drawer = false)
    }
    fun back() = when { drawer -> menu(false); ticket != null -> this; stack.isNotEmpty() -> copy(stack = stack.dropLast(1)); else -> select(Place.HOME) }
    fun endCapture(itemId: String?, completed: Boolean): StudyNavState {
        if (current.place != Place.CAPTURE || ticket != null) return this
        val parent = back()
        return if (completed && itemId != null) parent.push(Place.ITEM,itemId) else parent
    }
    fun launch(import: ImportTicket) = if (ticket != null) this else push(Place.CAPTURE, import.itemId).copy(ticket = import)
    fun imported(token: String, crop: String?, cancelled: Boolean): StudyNavState {
        val active = ticket ?: return this
        if (active.token != token) return this
        val idle = copy(ticket = null)
        return when { cancelled && !active.fromEditor -> idle.endCapture(null,false); crop != null -> idle.push(Place.CROP,crop); else -> idle }
    }
    fun notifyTask(id: String) = if (!id.matches(Regex("[a-f0-9-]{36}")) || id in notices) this else copy(notices = notices + id, deferred = deferred || protected)
    fun openNotice(s: Snapshot): StudyNavState {
        val id = notices.firstOrNull() ?: return this
        if (protected) return this
        val task = s.tasks.find { it.id == id }; val target = task?.itemId
        val next = when {
            task == null || target != null && s.items.none { it.id == target } -> push(Place.REMOVED)
            target != null && task.kind == TaskKind.ORGANIZE -> s.receipts.find { it.taskId == id }?.let { push(Place.RECEIPT,it.id) } ?: push(Place.ITEM,target)
            else -> push(Place.PROGRESS,id)
        }
        return next.copy(notices = notices.drop(1), deferred = false)
    }
}
