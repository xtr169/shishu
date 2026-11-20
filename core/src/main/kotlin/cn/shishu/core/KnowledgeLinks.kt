package cn.shishu.core

/** A role change moves associations by stable ID, including explicit removal tombstones; never evidence. */
object KnowledgeLinks {
    private val methodTypes=setOf(KnowledgeType.METHOD,KnowledgeType.METHOD_GROUP,KnowledgeType.CANDIDATE)
    fun retype(s:Snapshot,old:KnowledgePoint,changed:KnowledgePoint):Snapshot {
        val wasMethod=old.type in methodTypes;val isMethod=changed.type in methodTypes
        if(wasMethod==isMethod)return s
        val fromMethods=s.methodLinks.filter {it.methodId==old.id}
        val fromKnowledge=s.knowledgeLinks.filter {it.knowledgeId==old.id && it.role==LinkRole.INVOLVED}
        val involved=if(wasMethod)fromMethods.associate {it.itemId to it.active}else fromKnowledge.associate {it.itemId to it.active}
        var next=if(wasMethod)s.copy(methodLinks=s.methodLinks.filterNot {it.methodId==old.id},
            knowledgeLinks=s.knowledgeLinks+fromMethods.map {ItemKnowledgeLink(it.itemId,old.id,origin=it.origin,userEdited=it.userEdited,active=it.active)})
        else s.copy(knowledgeLinks=s.knowledgeLinks.filterNot {it.knowledgeId==old.id && it.role==LinkRole.INVOLVED},
            methodLinks=s.methodLinks+fromKnowledge.map {ItemMethodLink(it.itemId,old.id,it.userEdited,it.origin,it.active)})
        require(next.knowledgeLinks.groupBy {Triple(it.itemId,it.knowledgeId,it.role)}.values.all {ls->ls.map {it.active}.distinct().size==1} &&
            next.methodLinks.groupBy {it.itemId to it.methodId}.values.all {ls->ls.map {it.active}.distinct().size==1}) {"类型改变后的关联状态冲突，请先核对"}
        next=next.copy(knowledgeLinks=next.knowledgeLinks.sortedByDescending {it.userEdited}.distinctBy {Triple(it.itemId,it.knowledgeId,it.role)},
            methodLinks=next.methodLinks.sortedByDescending {it.userEdited}.distinctBy {it.itemId to it.methodId},
            items=next.items.map {item->if(item.id !in involved)item else {
                fun remove(labels:List<String>)=labels.filterNot {Knowledge.matches(old,it)}
                val toAdd=if(involved[item.id]==true)listOf(changed.name)else emptyList()
                if(wasMethod)item.copy(methods=remove(item.methods),aiMethods=remove(item.aiMethods),knowledge=(item.knowledge+toAdd).distinct())
                else item.copy(knowledge=remove(item.knowledge),aiKnowledge=remove(item.aiKnowledge),methods=(item.methods+toAdd).distinct())
            }})
        return next
    }
}
