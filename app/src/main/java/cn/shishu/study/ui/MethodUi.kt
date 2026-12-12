package cn.shishu.study.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

fun MethodOutcome.label() = when(this) { MethodOutcome.SUCCESS->"方法执行成功";MethodOutcome.BLOCKED->"此方法有卡点";MethodOutcome.CALCULATION_SLIP->"仅计算失误";MethodOutcome.UNASSESSED->"只尝试 / 尚无结论" }
fun Assistance.label() = when(this) {Assistance.INDEPENDENT->"无提示";Assistance.HINT->"用过提示";Assistance.SOLUTION->"看过解答 / 即时重做";Assistance.UNKNOWN->"提示情况未知（不计分）"}
fun AttemptBasis.label() = if(this==AttemptBasis.WORK_SHOWN) "有保存的作答依据（未经自动阅卷）" else "用户自述（未附作答依据）"
private fun timestamp(t:Long) = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(t))

@Composable fun MasteryPanel(a:MasteryEstimate?) {
    SheetCard("掌握估计 · ${a?.score?.toString() ?: "证据不足"}") {
        Text("0–100工程量表 · 本地回放 v${Mastery.VERSION} · 尚未校准，不是正确率或真实能力测量",style=MaterialTheme.typography.bodySmall)
        if(a!=null) {
            Text("截至 ${timestamp(a.asOf)} · ${a.samples}道不同题 / ${a.steps.size}次有效机会")
            Text("无提示成功 ${a.independent} 次 · 有作答依据 ${a.observed} 次 · 尚存卡点题 ${a.unresolved} 道",style=MaterialTheme.typography.bodySmall)
            Text(a.reason,color=MaterialTheme.colorScheme.secondary)
            a.halfLife?.let {Text("估计稳定度：约 ${it.roundToInt().coerceAtLeast(1)} 天半衰期（仅预测保持/提取）")}
            if(a.score==null) Text("至少2次有效机会、总权重≥1.2才显示数值；同题一天内重复不叠加。真实卡点仍保留。")
            MasteryChart(a)
        }
        Text("为什么是这个分数：对每次明确使用的方法表现回放。提示、自述、同题及短间隔限权；间隔后换题独立成功增长稳定度。时间下降是模型预测，不证明你已经不会。",style=MaterialTheme.typography.bodySmall)
    }
}

@Composable private fun MasteryChart(a:MasteryEstimate) {
    val points=remember(a){a.curve()};if(points.size<2)return
    val primary=MaterialTheme.colorScheme.primary;val secondary=MaterialTheme.colorScheme.tertiary;val grid=MaterialTheme.colorScheme.outlineVariant
    val start=points.first().time;val end=points.last().time
    Text("估计曲线（0–100）",style=MaterialTheme.typography.titleSmall)
    Canvas(Modifier.fillMaxWidth().height(190.dp).semantics {contentDescription="历史模型推算为实线，未来30天预测为虚线；圆点表示真实尝试时刻，纵坐标为模型更新值"}) {
        fun x(t:Long)=((t.toDouble()-start)/(end.toDouble()-start).coerceAtLeast(1.0)*size.width).toFloat()
        fun y(v:Double)=(size.height*(1-v/100)).toFloat()
        for(v in listOf(0.0,50.0,100.0))drawLine(grid,Offset(0f,y(v)),Offset(size.width,y(v)),1.dp.toPx())
        points.zipWithNext().forEach {(p,q)-> drawLine(if(q.future)secondary else primary,Offset(x(p.time),y(p.value)),Offset(x(q.time),y(q.value)),2.dp.toPx(),
            pathEffect=if(q.future)PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(),5.dp.toPx()))else null)}
        drawLine(grid,Offset(x(a.asOf),0f),Offset(x(a.asOf),size.height),1.dp.toPx())
        a.steps.filter {it.enough && it.time in start..a.asOf}.takeLast(60).forEach {step->drawCircle(primary,4.dp.toPx(),Offset(x(step.time),y(step.anchor)))}
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(dateLabel(start),style=MaterialTheme.typography.labelSmall);Text("截至此刻 │ 未来30天",style=MaterialTheme.typography.labelSmall)}
    Text("实线：历史模型推算；虚线：假设没有新证据的未来预测。点：真实作答记录时刻，其高度仍是模型值，非实测能力。",style=MaterialTheme.typography.bodySmall)
}

@Composable fun visibleMethodAttempts(s: Snapshot, itemId: String? = null): List<MethodAttempt> {
    if (!s.preferences.memoryEnabled) return emptyList()
    return key(remember(s, itemId) { Any() }) {
        backgroundValue(emptyList<MethodAttempt>(), Unit) {
            AutomaticMethods.visible(s, itemId).sortedByDescending { it.time }
        }
    }
}

@Composable fun MethodPanel(vm:StudyViewModel,s:Snapshot,item:Item,attempts:List<MethodAttempt>,openMethod:(String)->Unit) {
    var picker by remember(item.id){mutableStateOf(false)};var recording by remember(item.id){mutableStateOf(false)}
    var another by remember(item.id){mutableStateOf(false)}
    val linked=backgroundValue(emptyList<KnowledgePoint>(),s.methodLinks,s.knowledgePoints,item.id) {
        val ids=s.methodLinks.filter {it.itemId==item.id && it.active}.map {it.methodId}.toSet();s.knowledgePoints.filter {it.id in ids}
    }
    val estimates=LocalMastery.current;val go=LocalStudyOpen.current
    SheetCard("涉及 / 可用的方法") {
        Text("列出备选思路不会加分或扣分。只有本次实际使用的方法表现才参与估计。",style=MaterialTheme.typography.bodySmall)
        if(linked.isEmpty())Text("尚未关联具体方法，可以从目录选择。")
        LazyColumn(Modifier.heightIn(max=300.dp)) {items(linked,key={it.id},contentType={it.type}) {p->
            Column {
                val available=s.methodLinks.any {it.itemId==item.id && it.methodId==p.id && it.active}
                TextButton({openMethod(p.id)}){Text("${p.name} · ${if(p.type==KnowledgeType.CANDIDATE) "待核对" else if(p.type==KnowledgeType.METHOD_GROUP) "方法组不评分" else if(!p.active) "已归档历史" else if(!s.preferences.memoryEnabled) "记忆已关闭" else estimates[p.id]?.score?.toString() ?: "证据不足"}")}
                if(available) TextButton({vm.action {vm.repo.change {MethodCatalog.link(it,item.id,p.id,false)}}}) {Text("移除此可用关联（保留尝试历史）")}}
        }}
        TextButton({picker=true}) {Text("关联一个方法 / 候选")}
    }
    SheetCard("本次实际使用") {
        when {
            item.kind != ItemKind.QUESTION -> Text("笔记只作整理，不产生方法表现。")
            !s.preferences.memoryEnabled -> Text("记忆已关闭，不采集或显示个人方法表现。")
            else -> {
                Text(if (attempts.isEmpty()) "暂无可核验的实际使用记录。这不表示不会，也不必每题补填。" else "共 ${attempts.size} 次有来源的作答。可在记录上核对原文、改判或拒绝。")
                val editable = !item.archived && !Captures.blocked(s,item.id)
                TextButton({another=false; recording=true}, enabled=editable) {Text("补录本次实际方法表现")}
                if (attempts.isNotEmpty()) TextButton({another=true; recording=true}, enabled=editable) {Text("我另做了一次，记录新作答")}
                if(attempts.isNotEmpty()) TextButton({vm.captureAction {
                    vm.repo.change { Dialogues.openMethods(it,item.id) }; val current=vm.repo.state.value
                    go(Place.DIALOGUE,current.dialogues.last { it.itemId==item.id && it.fields.all { field->field.kind==ReviewKind.METHOD_ATTEMPT } && Dialogues.current(current,it) }.id)
                }}){Text("逐项核对已有方法归属 / 证据")}
            }
        }
    }
    if(picker) NodePicker(s,"关联涉及的方法",setOf(KnowledgeType.METHOD,KnowledgeType.CANDIDATE),{picker=false}) {p->vm.action {vm.repo.change {MethodCatalog.link(it,item.id,p.id,true)};picker=false}}
    if(recording && s.preferences.memoryEnabled) MethodAttemptEditor(s,item,null,{recording=false}) {ps,work,id->vm.action {vm.repo.change {MethodLearning.record(it,item.id,ps,work,attemptId=id,anotherSitting=another)};recording=false;vm.notice.value="作答已记录，重复记录不增加机会"}}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun MethodAttemptEditor(s:Snapshot,item:Item,original:MethodAttempt?,close:()->Unit,save:(List<MethodPerformance>,String,String)->Unit) {
    val saveId=rememberSaveable(original?.id,item.id){original?.id ?: newId()}
    var performances by remember(original?.id){mutableStateOf(original?.performances ?: emptyList())}
    var work by rememberSaveable(original?.id,item.id){mutableStateOf(original?.work ?: item.work.take(12000))}
    var adding by remember {mutableStateOf(false)};var replacing by remember {mutableStateOf<Int?>(null)}
    ModalBottomSheet(onDismissRequest=close) {
        LazyPage {
            block("intro") {Text(if(original==null) "本次实际方法表现" else "修订同一次尝试",style=MaterialTheme.typography.titleLarge)
                Text(if(original==null) "只选实际用过的方法，说明结果和提示情况。没有使用的备选方法不评估。" else "原尝试ID和时间保持不变；修订会重算分数与稳定度，不增加强化次数。")
                Field(work,"本次学生作答（可选；修订保留原文）",{if(original==null)work=it.take(12000)},3)
                TextButton({adding=true},enabled=original==null && performances.size<12){Text("选择实际使用的方法")}}
            items(performances.indices.toList(),key={"performance:$it"},contentType={"method-performance"}) {i->
                val p=performances[i]
                fun update(value:MethodPerformance){performances=performances.toMutableList().also {it[i]=value}}
                SheetCard(s.knowledgePoints.find {it.id==p.methodId}?.name ?: "待归属") {
                    Row {TextButton({replacing=i}){Text("纠正归属")};if(original==null)TextButton({performances=performances.filterIndexed {index,_->index!=i}}){Text("移除")}}
                    Choices(MethodOutcome.entries.map {it.label()},p.outcome.label()){label->update(p.copy(outcome=MethodOutcome.entries.first {it.label()==label}))}
                    Choices(Assistance.entries.map {it.label()},p.assistance.label()){label->update(p.copy(assistance=Assistance.entries.first {it.label()==label}))}
                    if(original==null) Choices(AttemptBasis.entries.map {it.label()},p.basis.label()){label->update(p.copy(basis=AttemptBasis.entries.first {it.label()==label}))}
                    else Text(p.basis.label())
                    Field(p.evidence,if(p.basis==AttemptBasis.WORK_SHOWN) "逐字引用上方作答中体现此方法的内容" else "实际表现 / 卡在哪一步",{update(p.copy(evidence=it.take(2000)))},2)
                }
            }
            block("save") {Text("看过解答的即时重做不计独立强化；仅计算失误不会无依据扣方法理解。",style=MaterialTheme.typography.bodySmall)
                Button({save(performances,work,saveId)},enabled=performances.isNotEmpty() && performances.all {it.evidence.isNotBlank()},modifier=Modifier.fillMaxWidth()){Text(if(original==null) "保存实际尝试" else "保存修订并回放")}}
        }
    }
    if(adding || replacing!=null) NodePicker(s,"选择明确的具体方法",setOf(KnowledgeType.METHOD),{adding=false;replacing=null}) {p->
        if(replacing!=null)performances=performances.toMutableList().also {list->list[replacing!!]=list[replacing!!].copy(methodId=p.id)}
        else if(performances.none {it.methodId==p.id})performances=performances+MethodPerformance(p.id,MethodOutcome.UNASSESSED,assistance=Assistance.UNKNOWN,evidence="")
        adding=false;replacing=null
    }
}

internal fun ReadingList.MethodAttemptCard(vm:StudyViewModel,s:Snapshot,a:MethodAttempt,openItem:(String)->Unit) {
    val active=!a.excluded && a.id !in s.preferences.suppressedEventIds
    card("attempt:${a.id}", "实际尝试 · ${timestamp(a.time)}") {
        section { Text("资料v${a.inputVersion} · 修订v${a.revision} · ${if(active) "保留的来源记录" else "已排除，不参与计算"}",style=MaterialTheme.typography.bodySmall) }
        a.performances.forEach {p->
            section { Text("${s.knowledgePoints.find {it.id==p.methodId}?.name} · ${p.outcome.label()} · ${p.assistance.label()}") }
            val ref = p.source
            if (ref == null) {
                body(p.evidence, readerSource("attempt", a.itemId, a.id, p.methodId, "evidence"))
                section { Text(p.basis.label(),style=MaterialTheme.typography.bodySmall) }
            } else {
                section {
                    Text(if (p.confirmed) "学生已核对方法表现" else "AI 观察 · 未经学生确认",color=MaterialTheme.colorScheme.secondary)
                    Text("${ref.image?.let { "学生作答片段 · 裁剪 v${it.cropVersion}" } ?: "手填作答"} · 题目 v${ref.targetVersion}",style=MaterialTheme.typography.bodySmall)
                }
                body(ref.quote, readerSource("attempt", a.itemId, a.id, ref.methodId, "quote"))
                body("AI 当时的依据：${ref.reason}", readerSource("attempt", a.itemId, a.id, ref.methodId, "reason"))
                section { key(a.id, ref.methodId, a.revision) { ObservedMethodRow(vm,s,a,p,ref) } }
            }
        }
        section { AttemptActions(vm,s,a,openItem,active) }
        if(a.history.isNotEmpty()) gate("history", "修订历史（${a.history.size}）") {
            a.history.forEach { history ->
                section { Text("v${history.revision} · ${history.reason}") }
                history.before.forEach { entry -> body("${s.knowledgePoints.find { it.id == entry.methodId }?.name} · ${entry.outcome.label()}：${entry.evidence}",
                    readerSource("attempt", a.id, history.revision.toString(), entry.methodId)) }
            }
        }
    }
}

@Composable private fun AttemptActions(vm:StudyViewModel,s:Snapshot,a:MethodAttempt,openItem:(String)->Unit,active:Boolean) {
        var edit by remember {mutableStateOf(false)};var action by remember {mutableStateOf("")}
        TextButton({openItem(a.itemId)}){Text("回到具体题目")}
        if(active) Row {if(a.performances.all {it.source==null}) TextButton({edit=true}){Text("修订归属 / 结果")};TextButton({action="exclude"}){Text("排除整次")};TextButton({action="delete"}){Text("删除")}}
    if(action.isNotBlank()) Confirm(if(action=="delete") "删除此实际尝试？" else "排除此尝试？","分数与稳定度会一起重算，旧AI提议不能复活它。原题保留。",{action=""}) {vm.action {vm.repo.change {MethodLearning.exclude(it,a.id,action=="delete")};action=""}}
    if(edit) MethodAttemptEditor(s,s.item(a.itemId),a,{edit=false}) {ps,_,_->vm.action {vm.repo.change {current->require(current.preferences.memoryEnabled && current.methodAttempts.single { it.id == a.id }.revision == a.revision) { "记录或授权已变，请重新打开" }; MethodLearning.revise(current,a.id,ps,"用户手动纠正方法归属/表现")};edit=false}}
}

@Composable private fun ObservedMethodRow(vm: StudyViewModel, s: Snapshot, attempt: MethodAttempt, row: MethodPerformance, ref: MethodWorkRef) {
    var edit by remember { mutableStateOf(false) }; var reject by remember { mutableStateOf(false) }; var picking by remember { mutableStateOf(false) }
    var method by remember { mutableStateOf(row.methodId) }; var outcome by remember { mutableStateOf(row.outcome) }; var assistance by remember { mutableStateOf(row.assistance) }
    if (ref.hintEventId != null) Text("原观察的帮助依据：同次学习记录已勾选用过提示。",style=MaterialTheme.typography.bodySmall)
    else if (ref.assistanceQuote.isNotBlank()) Text("原观察的帮助依据：「${ref.assistanceQuote}」",style=MaterialTheme.typography.bodySmall)
    Row { TextButton({edit=true}) {Text("核对 / 纠正此行")}; TextButton({reject=true}) {Text("不成立")} }
    if (edit) AlertDialog(onDismissRequest={edit=false},title={Text("核对这条实际表现")},text={ ReadingPage(Modifier.fillMaxWidth(), PaddingValues(0.dp)) {
        card("confirm:${attempt.id}", "作答引文") { body(ref.quote, readerSource("attempt", attempt.itemId, attempt.id, ref.methodId, "confirm")) }
        block("options") { TextButton({picking=true}) { Text("方法：${s.knowledgePoints.find { it.id == method }?.name}") }
        Choices(MethodOutcome.entries.map {it.label()},outcome.label()) {choice->outcome=MethodOutcome.entries.single {it.label()==choice}}
        Choices(Assistance.entries.map {it.label()},assistance.label()) {choice->assistance=Assistance.entries.single {it.label()==choice}}
        }
    } },confirmButton={TextButton({vm.action {vm.repo.change {AutomaticMethods.correct(it,attempt.id,attempt.revision,ref.methodId,method,outcome,assistance)};edit=false}}) {Text("确认此行并重算")}},dismissButton={TextButton({edit=false}) {Text("取消")}})
    if (picking) NodePicker(s,"纠正实际方法",setOf(KnowledgeType.METHOD),{picking=false}) { method=it.id; picking=false }
    if (reject) Confirm("否定这条观察？","此行不再参与回放；不改变作答原文或同次的其他方法。",{reject=false}) {vm.action {vm.repo.change {AutomaticMethods.reject(it,attempt.id,attempt.revision,ref.methodId)};reject=false}}
}

@Composable fun MethodStructureActions(vm:StudyViewModel,s:Snapshot,p:KnowledgePoint) {
    var merge by remember {mutableStateOf(false)};var split by remember {mutableStateOf(false)};var names by remember {mutableStateOf("")}
    val manage=LocalOpenProposal.current
    if(!p.active)return
    ChildMethodAction(vm,p)
    if(p.type==KnowledgeType.METHOD_GROUP)return
    Row {TextButton({merge=true}){Text("合并到同一方法")};TextButton({split=true}){Text("替换为多个独立方法（旧功能）")}}
    if(merge)NodePicker(s,"合并目标（先核对条件相同）",setOf(KnowledgeType.METHOD),{merge=false}) {t->merge=false;vm.action {vm.repo.change {KnowledgeActions.propose(it,"合并「${p.name}」到「${t.name}」",
        listOf(KnowledgeChange(KnowledgeOperation.MERGE,"用户选择同义方法，预览证据和关联影响",ref=p.id,expectedRevision=p.revision,target=t.id)),listOf(p.id,t.id))};manage(vm.repo.state.value.knowledgeProposals.last().id)}}
    if(split)AlertDialog(onDismissRequest={split=false},title={Text("替换方法（2–12项，不是父子层级）")},text={Column {Text("每行一个新方法名。原方法与证据保留，新方法先不评分；请再逐条核对历史尝试的真实归属，不能把一份记录复制给多个技巧。")
        Field(names,"每行一个具体方法名",{names=it},4)}},confirmButton={TextButton({vm.action {val children=names.lines().map {it.trim()}.filter {it.isNotBlank()}.map {name->p.copy(id=newId(),name=name,aliases=emptyList(),source="从${p.name}拆分；适用条件待单独核对",confidence=Confidence.PENDING)}
        vm.repo.change {MethodCatalog.split(it,p.id,children)};split=false}}){Text("确认拆分，保留证据")}},dismissButton={TextButton({split=false}){Text("取消")}})
}
