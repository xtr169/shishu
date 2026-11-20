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

val LocalKnowledgeManager = compositionLocalOf<(String?,String?,String?)->Unit> { {_,_,_->} }
private fun ProposalState.label() = when(this) { ProposalState.PENDING->"待确认";ProposalState.APPLIED->"已应用";ProposalState.REJECTED->"已拒绝";ProposalState.STALE->"已失效" }
private fun KnowledgeOperation.label() = when(this) { KnowledgeOperation.ADD->"新增";KnowledgeOperation.UPDATE->"更新 / 移动";KnowledgeOperation.MERGE->"合并";KnowledgeOperation.ARCHIVE->"归档";KnowledgeOperation.RESTORE->"恢复";KnowledgeOperation.LINK->"关联资料" }

@Composable fun KnowledgeManagement(vm:StudyViewModel,s:Snapshot,initialItem:String?,initialRoot:String?,initialProposal:String?,openItem:(String)->Unit) {
    val seedTask=s.tasks.find {initialProposal=="task:${it.id}"}
    val seedProposal=initialProposal?.takeUnless {it.startsWith("task:")}
    var request by rememberSaveable(initialItem,initialRoot,initialProposal) {mutableStateOf(seedTask?.request.orEmpty())}
    var selected by rememberSaveable(initialItem,initialProposal) {mutableStateOf(seedTask?.knowledgeSources?.map {it.itemId}?.filter {id->s.items.any {it.id==id && !it.archived}} ?: listOfNotNull(initialItem))}
    var roots by rememberSaveable(initialRoot,initialProposal) {mutableStateOf(seedTask?.knowledgeRoots?.filter {id->s.knowledgePoints.any {it.id==id}} ?: listOfNotNull(initialRoot))}
    var previous by rememberSaveable(initialProposal) {mutableStateOf(seedTask?.previousKnowledgeProposal ?: seedProposal)}
    var proposalId by rememberSaveable(initialProposal) {mutableStateOf(seedProposal)}
    var chooseMaterial by remember {mutableStateOf(false)};var chooseRoot by remember {mutableStateOf(false)}
    var historyLimit by remember {mutableIntStateOf(20)}
    val proposals=backgroundValue(emptyList<KnowledgeProposal>(),s.knowledgeProposals,historyLimit) {s.knowledgeProposals.sortedByDescending {it.createdAt}.take(historyLimit)}
    val tasks=backgroundValue(emptyList<StudyTask>(),s.tasks) {s.tasks.filter {it.kind==TaskKind.KNOWLEDGE}.sortedByDescending {it.createdAt}.take(20)}
    fun correct(p:KnowledgeProposal) {
        previous=p.id;request="请根据以下纠正重新提出提案："
        selected=p.sources.map {it.itemId}.filter {id->s.items.any {it.id==id && !it.archived}}
        roots=s.tasks.find {it.id==p.taskId}?.knowledgeRoots.orEmpty().filter {id->s.knowledgePoints.any {it.id==id}}
        proposalId=null
    }
    val proposal=s.knowledgeProposals.find {it.id==proposalId}
    if(proposal!=null) {
        ProposalPreview(vm,s,proposal,openItem,{proposalId=null}) {
            correct(proposal)
        }
        // A separate stored field retains the thread reference when returning to the composer.
    } else {
        LazyPage {
            block("intro") {
                Text("让结构，随资料生长",style=MaterialTheme.typography.headlineSmall)
                Text("描述新增、改名、移动、添加子方法、交叉入口、合并或归档的要求。发送后只生成提案，影响既有内容的改动须你确认。")
                Text("只发送下面选中的资料正文及有界结构。不会自动上传旧题库、作答历史或原图。图中条件尚未整理时，请先完成资料识别。",style=MaterialTheme.typography.bodySmall)
                Field(request,"告诉 AI 要怎样整理",{request=it.take(6000)},4)
                Text("资料：${selected.size}/8 · 目录范围：${roots.size}/8")
                Row {TextButton({chooseMaterial=true}){Text("选择真实资料")};TextButton({chooseRoot=true}){Text("选择节点范围")}}
                selected.forEach {id->Row {TextButton({openItem(id)},Modifier.weight(1f)){Text(s.items.find {it.id==id}?.title?.ifBlank {"查看资料"} ?: "已删除")};TextButton({selected=selected-id}){Text("移除")}}}
                roots.forEach {id->TextButton({roots=roots-id}){Text("范围：${s.knowledgePoints.find {it.id==id}?.name ?: "已删除"} · 移除")}}
                Text(if(roots.isEmpty()) "200节点以内提供完整结构；大库需选相关子树，超限明确停止。没有资料时，以这次明确要求作为来源。" else "提供所选子树与必要父路径；最多200节点，超限请缩小范围。",style=MaterialTheme.typography.bodySmall)
                previous?.let {id->Text("正在修订提案：${s.knowledgeProposals.find {it.id==id}?.request ?: id}");TextButton({previous=null}){Text("改为独立要求")}}
                Button({vm.action {vm.repo.change {KnowledgeRequests.enqueue(it,request,selected,roots,previous)};request="";vm.notice.value="结构任务已保存，可离开页面；结果在这里和后台任务页查看"}},enabled=request.isNotBlank(),modifier=Modifier.fillMaxWidth()) {Text("发送整理要求")}
                TextButton({vm.action {vm.repo.change {LegacyPresets.proposeCleanup(it)};proposalId=vm.repo.state.value.knowledgeProposals.last().id}}) {Text("预览清理未使用的旧预置（离线）")}
            }
            items(tasks,key={"task:${it.id}"},contentType={"task"}) {task->
                SheetCard("${task.kind.label()} · ${task.status.displayName()}") {
                    Text(task.request);if(task.status==TaskStatus.RUNNING)TaskWaiting(task)
                    if(task.error.isNotBlank())Text(task.error)
                    Row {if(task.status !in TaskQueue.terminal)TextButton({vm.action {vm.scheduler.stop(task.id)}}){Text("取消任务")}
                        if(task.status in setOf(TaskStatus.FAILED,TaskStatus.PAUSED,TaskStatus.INTERRUPTED,TaskStatus.WAITING_CONFIG))TextButton({vm.action {vm.repo.change {TaskQueue.retry(it,task.id)}}}){Text("重试（可能计费）")}}
                    TextButton({request=task.request;selected=task.knowledgeSources.map {it.itemId}.filter {id->s.items.any {it.id==id && !it.archived}};roots=task.knowledgeRoots.filter {id->s.knowledgePoints.any {it.id==id}};previous=task.previousKnowledgeProposal}){Text("使用当前资料重新提出要求")}
                }
            }
            block("history-heading") {Text("提案与历史",style=MaterialTheme.typography.titleLarge);if(proposals.isEmpty())Text("还没有提案。知识库不会自行生成默认目录。")}
            items(proposals,key={it.id},contentType={"proposal"}) {p->
                SheetCard("${p.state.label()} · ${p.reply.changes.size}项") {
                    Text(p.request);Text(p.result,style=MaterialTheme.typography.bodySmall)
                    Row {TextButton({proposalId=p.id}){Text("逐项预览 / 来源 / 历史")};TextButton({correct(p)}){Text("继续告诉 AI 哪里不对")}}
                }
            }
            if(proposals.size<s.knowledgeProposals.size)block("more") {TextButton({historyLimit+=20}){Text("加载更多历史")}}
        }
    }
    if(chooseMaterial) MaterialPicker(s,selected,{chooseMaterial=false}) {selected=it}
    if(chooseRoot)NodePicker(s,"选择本次结构范围",KnowledgeType.entries.toSet(),{chooseRoot=false}) {p->if(roots.size<8)roots=(roots+p.id).distinct();chooseRoot=false}
}

@Composable private fun MaterialPicker(s:Snapshot,selected:List<String>,close:()->Unit,choose:(List<String>)->Unit) {
    var query by remember {mutableStateOf("")};var offset by remember(query){mutableIntStateOf(0)}
    val items=backgroundValue(emptyList<Item>(),s.items,s.captures,query) {s.items.filter {!it.archived && !Captures.blocked(s,it.id) && (query.isBlank() || normalize(query) in normalize(it.title+it.text))}.sortedByDescending {it.updatedAt}}
    AlertDialog(onDismissRequest=close,title={Text("选择资料（最多8份）")},text={Column {
        Field(query,"本地搜索资料",{query=it})
        LazyColumn(Modifier.heightIn(max=360.dp)) {items(items.drop(offset).take(50),key={it.id}) {item->Row {
            Checkbox(item.id in selected,{checked->if(!checked)choose(selected-item.id)else if(selected.size<8)choose(selected+item.id)})
            Text(item.title.ifBlank {"未命名资料"},Modifier.padding(top=12.dp))
        }}}
        Row {if(offset>0)TextButton({offset=(offset-50).coerceAtLeast(0)}){Text("上一页")};if(offset+50<items.size)TextButton({offset+=50}){Text("下一页")}}
    }},confirmButton={TextButton(close){Text("完成选择")}})
}
private data class PreviewState(val impact:KnowledgeImpact?=null,val error:String="正在校验当前库…")
@Composable private fun ProposalPreview(vm:StudyViewModel,s:Snapshot,p:KnowledgeProposal,openItem:(String)->Unit,close:()->Unit,correct:()->Unit) {
    var confirming by remember(p.id){mutableStateOf(false)}
    val preview=backgroundValue(PreviewState(),p,s.catalogRevision,s.preferences,s.items,s.knowledgePoints,s.knowledgeLinks,s.methodLinks,s.methodAttempts,s.tasks,s.messages,s.events,s.knowledgeHistory,s.knowledgeProposals) {
        runCatching {KnowledgeChanges.preview(s,p)}.fold({PreviewState(it,"")},{PreviewState(error=it.message ?: "当前不能应用")})
    }
    val history=s.knowledgeHistory.lastOrNull {it.proposalId==p.id}
    val before=preview.impact?.before ?: history?.before.orEmpty();val after=preview.impact?.after ?: history?.after.orEmpty()
    val names=backgroundValue(emptyMap<String,KnowledgePoint>(),s.knowledgePoints,before,after){(s.knowledgePoints+before+after).associateBy {it.id}}
    val previousNames=backgroundValue(emptyMap<String,KnowledgePoint>(),s.knowledgePoints,before){(s.knowledgePoints+before).associateBy {it.id}}
    fun path(point:KnowledgePoint?,oldVersion:Boolean=false):String {
        if(point==null)return "无"
        val values=mutableListOf(point.name);var parent=point.parentId;val seen=mutableSetOf(point.id)
        val index=if(oldVersion)previousNames else names
        while(parent!=null && seen.add(parent) && values.size<100){val n=index[parent] ?: break;values+=n.name;parent=n.parentId}
        return values.reversed().joinToString(" › ")
    }
    LazyPage {
        block("heading") {
            TextButton(close){Text("‹ 返回整理与提案历史")}
            Text("结构提案 · ${p.state.label()}",style=MaterialTheme.typography.headlineSmall)
            Text(p.request);Text(p.result);Text("目录版本 ${p.revision} · ${p.sources.size}份资料 · 请求 ${p.taskId ?: "本地人工操作"}",style=MaterialTheme.typography.bodySmall)
            if(p.reply.explanation.isNotBlank())Text("模型建议理由（不代表执行结果）：${p.reply.explanation}")
            Text("新增、改名、移动和归档不会产生学习次数。方法组不评分；子方法从证据不足开始。",style=MaterialTheme.typography.bodySmall)
            if(preview.impact!=null) {
                Text("影响 ${preview.impact!!.itemIds.size}份资料 / ${preview.impact!!.attemptIds.size}条尝试 / ${after.size}个节点")
                preview.impact!!.warnings.forEach {Text(it,color=MaterialTheme.colorScheme.tertiary)}
            } else if(p.state==ProposalState.PENDING) Text(preview.error,color=MaterialTheme.colorScheme.error)
            if(history!=null)Text("应用时：${history.itemCount}份资料、${history.attemptCount}条尝试；${if(history.userConfirmed) "用户明确确认" else "已授权自动新增"}，结果revision ${history.revision}")
        }
        items(p.sources,key={"source:${it.itemId}"}) {source->
            TextButton({openItem(source.itemId)},enabled=s.items.any {it.id==source.itemId}) {Text("来源：${s.items.find {it.id==source.itemId}?.title ?: "资料已删除（仅保留来源ID）"} · v${source.inputVersion}")}
        }
        items(p.reply.changes.indices.toList(),key={"op:$it"},contentType={"operation"}) {i->val c=p.reply.changes[i]
            SheetCard("${i+1}. ${c.operation.label()} · ${c.node?.name ?: names[c.ref]?.name ?: c.ref.orEmpty()}") {
                Text(c.reason);c.target?.let {Text("合并目标：${names[it]?.name ?: it}")}
                if(c.operation==KnowledgeOperation.LINK)Text("关联资料：${s.items.find {it.id==c.itemId}?.title ?: c.itemId}")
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
                Button({confirming=true},enabled=preview.impact!=null,modifier=Modifier.fillMaxWidth()){Text("确认整批影响并应用")}
                TextButton({vm.action {vm.repo.change {KnowledgeActions.reject(it,p.id)}}}){Text("拒绝本提案")}
            }
            TextButton(correct){Text("返回并继续说明哪里不对")}
            Text("应用前再次核验当前库；冲突会阻止整批提交。确认结构不确认题干、错因或方法表现。",style=MaterialTheme.typography.bodySmall)
        }
    }
    if(confirming)Confirm("确认应用这整批结构变更？","将影响${preview.impact?.itemIds?.size ?: 0}份资料和${preview.impact?.attemptIds?.size ?: 0}条尝试关联。所有依赖一起提交；归档仅从活动树移除，保留题目与历史。",{confirming=false}) {
        vm.action {vm.repo.change {KnowledgeActions.accept(it,p.id)};confirming=false;vm.notice.value="已按当前库校验并提交，具体结果见提案状态"}
    }
}

@Composable fun KnowledgeArchiveActions(vm:StudyViewModel,s:Snapshot,p:KnowledgePoint) {
    val manage=LocalKnowledgeManager.current
    if(p.active) TextButton({vm.action {vm.repo.change {KnowledgeActions.archive(it,p,true)};manage(null,null,vm.repo.state.value.knowledgeProposals.last().id)}}){Text("预览归档此节点及后代（保留历史）")}
    else if(p.archived && p.supersededBy.isEmpty())TextButton({vm.action {vm.repo.change {KnowledgeActions.restore(it,p)};manage(null,null,vm.repo.state.value.knowledgeProposals.last().id)}}){Text("预览恢复原身份")}
}

@Composable fun ChildMethodAction(vm:StudyViewModel,p:KnowledgePoint) {
    var adding by remember {mutableStateOf(false)};var name by remember {mutableStateOf("")};var conditions by remember {mutableStateOf("")};var steps by remember {mutableStateOf("")}
    val manage=LocalKnowledgeManager.current
    TextButton({adding=true}){Text("添加真正的子方法")}
    if(adding)AlertDialog(onDismissRequest={adding=false},title={Text("在「${p.name}」下添加子方法")},text={Column {
        Text("父方法将作为不评分的方法组，旧证据保留；新子方法无证据，不复制评分。先预览，再确认。")
        Field(name,"具体子方法名称",{name=it});Field(conditions,"适用条件",{conditions=it},2);Field(steps,"可执行步骤",{steps=it},3)
    }},confirmButton={TextButton({vm.action {vm.repo.change {KnowledgeActions.child(it,p,name,conditions,steps)};adding=false;manage(null,null,vm.repo.state.value.knowledgeProposals.last().id)}},enabled=name.isNotBlank()&&conditions.isNotBlank()&&steps.isNotBlank()){Text("预览影响")}},dismissButton={TextButton({adding=false}){Text("取消")}})
}
