package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel

val LocalOpenProposal = compositionLocalOf<(String)->Unit> { {} }
private fun ProposalState.label() = when(this) { ProposalState.PENDING->"待确认";ProposalState.APPLIED->"已应用";ProposalState.REJECTED->"已拒绝";ProposalState.STALE->"已失效" }
private fun KnowledgeOperation.label() = when(this) { KnowledgeOperation.ADD->"新增";KnowledgeOperation.UPDATE->"更新 / 移动";KnowledgeOperation.MERGE->"合并";KnowledgeOperation.ARCHIVE->"归档";KnowledgeOperation.RESTORE->"恢复";KnowledgeOperation.LINK->"关联资料" }

@Composable fun KnowledgeManagement(vm:StudyViewModel,s:Snapshot,proposalId:String?,openItem:(String)->Unit,back:()->Unit) {
    val open = LocalOpenProposal.current
    var revise by rememberSaveable(proposalId) { mutableStateOf(false) }
    var request by rememberSaveable(proposalId) { mutableStateOf("") }
    val proposal = s.knowledgeProposals.find { it.id==proposalId }
    if(proposal!=null) {
        ProposalPreview(vm,s,proposal,openItem,back) { revise=true }
        if(revise) AlertDialog(onDismissRequest={revise=false},title={Text("修订此建议")},text={ Column {
            Text("仅发送这份建议、原范围内的节点与所列资料正文。这是另一次模型请求，可能计费。")
            Field(request,"需要改哪里？",{request=it.take(6000)},3)
        } },confirmButton={TextButton({ vm.action { vm.repo.change { KnowledgeRequests.revise(it,proposal.id,request) };revise=false;request="";vm.notice.value="修订已排队，结果保存在目录历史" } },enabled=request.isNotBlank()){Text("发送这次修订")} },dismissButton={TextButton({revise=false}){Text("取消")}})
    } else if(proposalId!=null) Page { EmptyState("这份建议已移除","请返回来处查看资料。") } else LazyPage {
        block("heading") { Text("目录建议与历史",style=MaterialTheme.typography.headlineSmall); if(s.knowledgeProposals.isEmpty())Text("收录并授权整理后，目录变更会记录在这里。") }
        items(s.knowledgeProposals.sortedByDescending { it.createdAt },key={it.id}) { entry -> SheetCard(entry.request) {
            Text(entry.result); TextButton({open(entry.id)}) { Text(if(entry.state==ProposalState.PENDING) "查看建议" else "查看变更记录") }
        } }
        block("cleanup") { TextButton({vm.action {vm.repo.change { LegacyPresets.proposeCleanup(it) };open(vm.state.value.knowledgeProposals.last().id)}}){Text("预览清理未使用的旧预置（离线）")} }
    }
}
private data class PreviewState(val impact:KnowledgeImpact?=null,val error:String="正在校验当前库…")
@Composable private fun ProposalPreview(vm:StudyViewModel,s:Snapshot,p:KnowledgeProposal,openItem:(String)->Unit,close:()->Unit,correct:()->Unit) {
    val go=LocalStudyOpen.current
    var confirming by remember(p.id){mutableStateOf<String?>(null)}
    val preview=backgroundValue(PreviewState(),p,s.catalogRevision,s.preferences,s.receipts,s.items,s.knowledgePoints,s.knowledgeLinks,s.methodLinks,s.methodAttempts,s.tasks,s.messages,s.events,s.knowledgeHistory,s.knowledgeProposals) {
        runCatching {KnowledgeChanges.preview(s,p)}.fold({PreviewState(it,"")},{PreviewState(error=it.message ?: "当前不能应用")})
    }
    val history=s.knowledgeHistory.lastOrNull {it.proposalId==p.id}
    val before=preview.impact?.before ?: history?.before.orEmpty();val after=preview.impact?.after ?: history?.after.orEmpty()
    val names=backgroundValue(emptyMap<String,KnowledgePoint>(),s.knowledgePoints,before,after){(s.knowledgePoints+before+after).associateBy {it.id}}
    val previousNames=backgroundValue(emptyMap<String,KnowledgePoint>(),s.knowledgePoints,before){(s.knowledgePoints+before).associateBy {it.id}}
    val receipt=s.receipts.find { p.taskId!=null && it.taskId==p.taskId }
    val itemsById=LocalLibrary.current.index.items
    fun material(id:String?):String {
        val target=receipt?.targets?.find { it.itemId==id }
        return itemsById[id]?.let { IntakeProjector.title(it,target) } ?: target?.let { "${it.label} · ${if(it.body==BodyState.SAVED) "已移除" else "尚未保存"}" } ?: "资料已移除"
    }
    fun nodeName(id:String?)=names[id]?.name ?: p.reply.changes.firstOrNull { id!=null && it.localId==id }?.node?.name ?: "历史节点"
    var showAffected by rememberSaveable(p.id) { mutableStateOf(false) }
    fun path(point:KnowledgePoint?,oldVersion:Boolean=false):String {
        if(point==null)return "无"
        val values=mutableListOf(point.name);var parent=point.parentId;val seen=mutableSetOf(point.id)
        val index=if(oldVersion)previousNames else names
        while(parent!=null && seen.add(parent) && values.size<100){val n=index[parent] ?: break;values+=n.name;parent=n.parentId}
        return values.reversed().joinToString(" › ")
    }
    LazyPage {
        block("heading") {
            TextButton(close){Text("返回来处")}
            Text("结构提案 · ${p.state.label()}",style=MaterialTheme.typography.headlineSmall)
            Text(p.request);Text(p.result)
            if(p.reply.explanation.isNotBlank())Text("模型建议理由（不代表执行结果）：${p.reply.explanation}")
            Text("新增、改名、移动和归档不会产生学习次数。方法组不评分；子方法从证据不足开始。",style=MaterialTheme.typography.bodySmall)
            if(preview.impact!=null) {
                Text("影响 ${preview.impact!!.itemIds.size}份资料 / ${preview.impact!!.attemptIds.size}条尝试 / ${after.size}个节点")
                if(preview.impact!!.itemIds.isNotEmpty()) TextButton({showAffected=!showAffected}){Text(if(showAffected) "收起受影响资料" else "查看受影响资料")}
                preview.impact!!.warnings.forEach {Text(it,color=MaterialTheme.colorScheme.tertiary)}
            } else if(p.state==ProposalState.PENDING) Text(preview.error,color=MaterialTheme.colorScheme.error)
            if(p.state==ProposalState.APPLIED) {
                val ids=(history?.after.orEmpty().map { it.supersededBy.singleOrNull() ?: it.id } + p.reply.changes.mapNotNull { change -> change.ref?.let { if(it.startsWith("@")) Dialogues.stable("${p.id}:$it") else it } }).distinct()
                ids.mapNotNull { id -> s.knowledgePoints.find { it.id==id } }.forEach { node -> TextButton({go(Place.NODE,node.supersededBy.singleOrNull() ?: node.id)}){Text(if(node.archived) "查看归档历史 · ${node.name}" else "查看变更后的节点 · ${node.name}")} }
            }
            if(history!=null)Text("应用时：${history.itemCount}份资料、${history.attemptCount}条尝试；${if(history.userConfirmed) "用户明确确认" else "已授权自动新增"}")
        }
        if(showAffected) items(preview.impact?.itemIds.orEmpty().sorted(),key={"affected:$it"}) { id -> TextButton({openItem(id)},enabled=id in itemsById){Text(material(id))} }
        items(p.sources,key={"source:${it.itemId}"}) {source->
            TextButton({openItem(source.itemId)},enabled=source.itemId in itemsById) {Text("来源：${material(source.itemId)}")}
        }
        items(p.reply.changes.indices.toList(),key={"op:$it"},contentType={"operation"}) {i->val c=p.reply.changes[i]
            SheetCard("${i+1}. ${c.operation.label()} · ${c.node?.name ?: nodeName(c.ref)}") {
                Text(c.reason);c.target?.let {Text("合并目标：${nodeName(it)}")}
                if(c.operation==KnowledgeOperation.LINK)Text("关联资料：${material(c.itemId)}")
                if(c.operation==KnowledgeOperation.ARCHIVE)Text(if(c.subtree) "同时归档全部后代与交叉入口后代" else "仅移除此节点；须先移动活动后代")
            }
        }
        items(after,key={"after:${it.id}"},contentType={"node-change"}) {n->val old=before.find {it.id==n.id}
            SheetCard("${old?.name ?: "新增"} → ${n.name}") {
                Text("之前：${path(old,true)} · ${old?.type?.label() ?: "无"} · ${if(old?.archived==true) "归档" else "活动"}")
                Text("之后：${path(n)} · ${n.type.label()} · ${if(n.archived) "归档" else "活动"}")
                Text("交叉入口：${old?.crossParents.orEmpty().map {names[it]?.name ?: it}.joinToString()} → ${n.crossParents.map {names[it]?.name ?: it}.joinToString()}")
                if(old?.aliases!=n.aliases)Text("别名：${old?.aliases.orEmpty().joinToString()} → ${n.aliases.joinToString()}")
                if(old?.concept!=n.concept)Text("内容：${old?.concept.orEmpty()} → ${n.concept}")
                if(old?.conditions!=n.conditions)Text("条件：${old?.conditions.orEmpty()} → ${n.conditions}")
                if(old?.methods!=n.methods)Text("步骤：${old?.methods.orEmpty()} → ${n.methods}")
                if(old?.pitfalls!=n.pitfalls)Text("易错点：${old?.pitfalls.orEmpty()} → ${n.pitfalls}")
                if(old?.userEdited==true || old?.confidence==Confidence.CONFIRMED)Text("将影响你编辑/确认过的内容，请逐项核对。",color=MaterialTheme.colorScheme.tertiary)
            }
        }
        block("decisions") {
            if(p.state==ProposalState.PENDING) {
                if(p.needsDecision) Button({confirming=preview.impact?.signature()},enabled=preview.impact!=null,modifier=Modifier.fillMaxWidth()){Text("采用这组目录变更")}
                else Text(if(p.awaitsBodyOnly) "只等相应正文保存，不需要批准" else "已同意，等待正文")
                TextButton({vm.action {vm.repo.change {KnowledgeActions.reject(it,p.id)}}}){Text("拒绝本提案")}
            }
            TextButton(correct){Text("修订此建议")}
            Text("应用前再次核验当前库；冲突会阻止整批提交。确认结构不确认题干、错因或方法表现。",style=MaterialTheme.typography.bodySmall)
        }
    }
    confirming?.let { impact -> Confirm("确认应用这整批结构变更？","将影响${preview.impact?.itemIds?.size ?: 0}份资料和${preview.impact?.attemptIds?.size ?: 0}条尝试关联。所有依赖一起提交；归档仅从活动树移除，保留题目与历史。",{confirming=null}) {
        confirming=null; vm.action {vm.repo.change {KnowledgeActions.accept(it,p.id,impact)};vm.notice.value=vm.state.value.knowledgeProposals.single { it.id==p.id }.result}
    } }
}

@Composable fun KnowledgeArchiveActions(vm:StudyViewModel,s:Snapshot,p:KnowledgePoint) {
    val manage=LocalOpenProposal.current
    if(p.active) TextButton({vm.action {vm.repo.change {KnowledgeActions.archive(it,p,true)};manage(vm.repo.state.value.knowledgeProposals.last().id)}}){Text("预览归档此节点及后代（保留历史）")}
    else if(p.archived && p.supersededBy.isEmpty())TextButton({vm.action {vm.repo.change {KnowledgeActions.restore(it,p)};manage(vm.repo.state.value.knowledgeProposals.last().id)}}){Text("预览恢复原身份")}
}

@Composable fun ChildMethodAction(vm:StudyViewModel,p:KnowledgePoint) {
    var adding by remember {mutableStateOf(false)};var name by remember {mutableStateOf("")};var conditions by remember {mutableStateOf("")};var steps by remember {mutableStateOf("")}
    val manage=LocalOpenProposal.current
    TextButton({adding=true}){Text("添加真正的子方法")}
    if(adding)AlertDialog(onDismissRequest={adding=false},title={Text("在「${p.name}」下添加子方法")},text={Column {
        Text("父方法将作为不评分的方法组，旧证据保留；新子方法无证据，不复制评分。先预览，再确认。")
        Field(name,"具体子方法名称",{name=it});Field(conditions,"适用条件",{conditions=it},2);Field(steps,"可执行步骤",{steps=it},3)
    }},confirmButton={TextButton({vm.action {vm.repo.change {KnowledgeActions.child(it,p,name,conditions,steps)};adding=false;manage(vm.repo.state.value.knowledgeProposals.last().id)}},enabled=name.isNotBlank()&&conditions.isNotBlank()&&steps.isNotBlank()){Text("预览影响")}},dismissButton={TextButton({adding=false}){Text("取消")}})
}
