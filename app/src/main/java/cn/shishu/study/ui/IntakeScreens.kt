package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel
import coil.compose.AsyncImage
import java.io.File

@Composable internal fun ReceiptLinks(receipt: IntakeReceipt, s: Snapshot, open: (String)->Unit) {
    val items = LocalLibrary.current.index.items
    receipt.targets.filter { it.body == BodyState.SAVED && (it.itemId != receipt.sourceId || receipt.targets.size > 1) && it.mergedInto == null }.forEach { target ->
        val item = items[target.itemId]
        if (item != null) TextButton({open(item.id)},modifier=Modifier.fillMaxWidth()) { Text("${target.label} · ${IntakeProjector.title(item)}  →") }
        else Text("${target.label} · ${if(s.items.any { it.id==target.itemId }) "正在载入" else "已移除"}")
    }
}

@Composable internal fun IntakeSummary(s:Snapshot, item:Item, edit:()->Unit, open:(String)->Unit) {
    val go=LocalStudyOpen.current; val view=LocalLibrary.current.intakes[item.id] ?: return
    val receipt=view.receipt; val suggestions=s.knowledgeProposals.filter { it.taskId!=null && it.taskId==receipt?.taskId && it.needsDecision }
    SheetCard(if(receipt?.targets.orEmpty().size>1) "原始页 · 收录回执" else "收录回执") {
        Text(view.summary,style=MaterialTheme.typography.titleMedium)
        if(receipt!=null) ReceiptLinks(receipt,s,open)
        view.revisionAnchor?.let { anchor -> TextButton({go(Place.REVISION,anchor)}) { Text("修订 · 内容、作者或分题") } }
        if (receipt?.targets?.isNotEmpty() == true && view.action != IntakeAction.CHECK)
            TextButton({go(Place.RECEIPT,receipt.id)}) { Text("查看原页片段与核对记录") }
        when(view.action) {
            IntakeAction.CHECK -> Button({go(Place.RECEIPT,receipt?.id)},Modifier.fillMaxWidth()){Text(view.caption)}
            IntakeAction.EDIT -> Button(edit,Modifier.fillMaxWidth()){Text(view.caption)}
            IntakeAction.SETTINGS -> TextButton({go(Place.SETTINGS,null)}){Text(view.caption)}
            IntakeAction.PROGRESS -> TextButton({go(Place.PROGRESS,receipt?.taskId)}){Text(view.caption)}
            IntakeAction.DIRECTORY, IntakeAction.READ -> Unit
        }
        if(!receipt?.directoryNote.isNullOrBlank()) Text(receipt?.directoryNote.orEmpty())
        suggestions.forEach { suggestion -> TextButton({go(Place.PROPOSAL,suggestion.id)}){Text("目录调整建议 · ${suggestion.reply.changes.size} 项变更")} }
        val origin=s.receipts.find { it.targets.any { target -> target.itemId==item.id && item.id!=it.sourceId } }
        if(origin!=null) TextButton({go(Place.SOURCE,origin.id)}){Text("看这道题的原始页")}
        val history=s.receipts.filter { it.sourceId==item.id && it.id!=item.currentIntakeId }
        if(history.isNotEmpty()) ExpandSection("以前的收录","每次重裁分别保留") { history.forEach { old->TextButton({go(Place.RECEIPT,old.id)}){Text(dateLabel(old.createdAt)+" · 查看回执")} } }
    }
}

@Composable internal fun SourceImages(s:Snapshot,receipt:IntakeReceipt,originals:Boolean=false) {
    val dir=File(LocalContext.current.filesDir,"media"); val go=LocalStudyOpen.current
    for(source in receipt.images) {
        val media=s.media.find { it.id==if(originals) source.mediaId else source.effectiveMediaId }
        if(media!=null) AsyncImage(File(dir,media.file),if(originals) "收录时的原图，只读" else "本次确认的识别范围",Modifier.fillMaxWidth().heightIn(min=100.dp,max=360.dp))
    }
    if(!originals && receipt.images.isNotEmpty()) TextButton({go(Place.SOURCE,receipt.id)}){Text("看完整原图（仅本机）")}
}

@Composable fun ReceiptScreen(vm:StudyViewModel,s:Snapshot,id:String,open:(String)->Unit) {
    val receipt=s.receipts.find { it.id==id } ?: run { Page {EmptyState("这次收录已删除","请返回来处。")};return }
    val dialogue=receipt.taskId?.let { taskId -> s.dialogues.singleOrNull { it.sourceTaskId==taskId && it.itemId==receipt.sourceId } }
    val view=LocalLibrary.current.intakes[receipt.sourceId]; val go=LocalStudyOpen.current
    val current=s.item(receipt.sourceId).currentIntakeId==id && !Captures.blocked(s,receipt.sourceId) && dialogue?.invalidReason.isNullOrEmpty()
    val pending=receipt.targets.filter { it.body==BodyState.PENDING }
    var showUnassigned by rememberSaveable(id) { mutableStateOf(!receipt.defaultAdoption) }
    var selected by rememberSaveable(id){mutableStateOf(arrayListOf<String>())};var seen by rememberSaveable(id){mutableLongStateOf(-1)}
    var editing by remember(id){mutableStateOf<ReviewField?>(null)};var value by remember {mutableStateOf("")}
    val single=pending.singleOrNull();val ids=if(single!=null) { if(dialogue!=null && IntakeBodies.eligible(dialogue,IntakeBodies.text(dialogue,single.position))) setOf(single.itemId) else emptySet() } else selected.filter { id -> pending.any { it.itemId==id } }.toSet()
    fun save() { if(dialogue!=null) {
        val revision=if(single==null && seen>=0) seen else dialogue.revision;val operation=newId()
        vm.captureAction { vm.repo.saveBodies(id,revision,ids,operation);selected=arrayListOf();seen=-1 }
    } }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)){ReadingPage {
            block("result") {
                Text(if(current && view?.receipt==receipt) view.summary else if(current) "正在读回执…" else "历史回执 · 只读",style=MaterialTheme.typography.headlineSmall)
                ReceiptLinks(receipt,s,open); SourceImages(s,receipt)
                if(current && dialogue!=null) TextButton({go(Place.REVISION,receipt.sourceId)}) { Text("修订") }
                if (receipt.defaultAdoption && pending.isNotEmpty()) TextButton({showUnassigned=!showUnassigned}) { Text(if(showUnassigned) "收起未明范围" else "查看或手动整理未明范围") }
                if(receipt.targets.size<=1)TextButton({open(receipt.sourceId)}){Text("查看保存的资料")}
            }
            if (dialogue != null && receipt.localSegments.isNotEmpty()) gate("segments:$id", "原页未辨明的片段", "保留原文，不作学习证据") {
                cards.items(dialogue.fields.filter { it.id in receipt.localSegments }, key = { "segment:${it.id}" }, title = { "原页片段" }) { field ->
                    body(field.value.readable(), readerSource("receipt", receipt.id, field.id))
                }
            }
            if(!current && dialogue!=null && receipt.targets.singleOrNull()?.body==BodyState.SAVED) card("saved:$id", "本次收录保存的正文") {
                body(IntakeBodies.text(dialogue,0).value.text, readerSource("receipt", receipt.id, receipt.sourceId, "saved"))
            }
            if(dialogue!=null && showUnassigned) cards.items(receipt.targets.filter { it.body!=BodyState.SAVED },key={it.itemId},title={it.label}) { target ->
                val field=IntakeBodies.text(dialogue,target.position); val body=IntakeBodies.shown(dialogue,field).text
                    body(body, readerSource("receipt", receipt.id, target.itemId, field.id))
                    if(target.uncertainty.isNotBlank()) section { Text(target.uncertainty,color=MaterialTheme.colorScheme.tertiary) }
                    for (kind in listOf(ReviewKind.WORK, ReviewKind.ANNOTATION)) {
                        val lane = dialogue.fields.single { it.problem == target.position && it.kind == kind }
                        if (lane.value.text.isNotBlank() && lane.state !in setOf(ReviewState.REJECTED, ReviewState.UNSURE) &&
                            (lane.origin != ReviewOrigin.AI_CANDIDATE || current && receipt.transcriptionAllowed && s.preferences.autoAnalysis && s.preferences.autoConsent)) {
                            val label = if (kind == ReviewKind.WORK) "我的过程" else "教师批注"
                            val status = if (lane.origin == ReviewOrigin.AI_CANDIDATE) "转录候选，未人工核验" else "已保留的记录"
                            gate(lane.id, label, status) { body(lane.value.text, readerSource("receipt", receipt.id, target.itemId, lane.id)) }
                        }
                    }
                section {
                    if(target.body==BodyState.SKIPPED) Text("这次已跳过，候选仍保留") else if(current) {
                        val selectable=IntakeBodies.eligible(dialogue,field)
                        if(!selectable) Text("已锁定或有未解决的反馈；请逐项核对，不会随其他题保存")
                        if(pending.size>1) OutlinedButton({val retained=selected.takeIf { seen==dialogue.revision }.orEmpty();selected=ArrayList(if(target.itemId in retained) retained-target.itemId else retained+target.itemId);seen=dialogue.revision},enabled=selectable,modifier=Modifier.fillMaxWidth()) {
                            Text(if(seen==dialogue.revision && target.itemId in selected) "已选 · 取消选择" else "选择${target.label}")
                        }
                        if(selectable) TextButton({editing=field;value=body}){Text("修正这段正文")}
                        TextButton({vm.captureAction {vm.repo.change { IntakeBodies.skip(it,id,dialogue.revision,target.itemId) };selected=ArrayList(selected-target.itemId)}}){Text("这次跳过，保留候选")}
                    }
                }
            }
            block("more") {
                if(receipt.directoryNote.isNotBlank())Text(receipt.directoryNote)
                s.knowledgeProposals.filter { it.taskId!=null && it.taskId==receipt.taskId && it.needsDecision }.forEach { p->TextButton({go(Place.PROPOSAL,p.id)}){Text("查看目录建议（与正文分开）")} }
                if(dialogue!=null) TextButton({go(Place.DIALOGUE,dialogue.id)}){Text("逐项反馈 · 作答、批注与错因")}
            }
        } }
        if(showUnassigned && current && dialogue!=null && pending.isNotEmpty()) Surface(tonalElevation=3.dp){Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp)) {
            Text("随正文保存能归属本题的原文，学生作答与教师批注分开；不代表人工核验或确认错因。",style=MaterialTheme.typography.bodySmall)
            Button(::save,Modifier.fillMaxWidth(),enabled=ids.isNotEmpty() && (single!=null || seen==dialogue.revision)) { Text(if(single!=null) "保存这道题" else "保存已选的 ${ids.size} 道题") }
            if(single==null && selected.isNotEmpty() && seen!=dialogue.revision)Text("预览有变化，请重新选择范围")
        }}
    }
    editing?.let { field -> AlertDialog(onDismissRequest={editing=null},title={Text("修正候选正文")},text={Field(value,"正文",{value=it},4)},confirmButton={TextButton({vm.captureAction {
        vm.repo.change { current -> require(Dialogues.get(current,dialogue!!.id).revision==dialogue.revision){"预览已变化"};Dialogues.edit(current,dialogue.id,field.id,ReviewValue(text=value)) };editing=null
    }},enabled=value.isNotBlank()){Text("更新预览")}},dismissButton={TextButton({editing=null}){Text("取消")}}) }
}

@Preview(name="核对回执 · 360dp 大字",widthDp=360,fontScale=1.5f,showBackground=true)
@Composable private fun ReceiptLinksPreview(){ val source=Item(title="合成原始页");val child=Item(text="比较两个函数值",sourceIds=listOf(source.id));val receipt=IntakeReceipt(newId(),source.id,1,"a".repeat(64),emptyList(),targets=listOf(IntakeTarget(child.id,0,"6",BodyState.SAVED)))
    val snapshot=Snapshot(items=listOf(source,child));StudyTheme(Preferences(theme="dark",motion="reduce")){CompositionLocalProvider(LocalLibrary provides LibraryProjector().update(snapshot)){ SheetCard("已存子题 · 合成预览"){ReceiptLinks(receipt,snapshot){} } }} }
