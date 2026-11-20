package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel

val LocalKnowledgeTree = compositionLocalOf { KnowledgeTreeIndex(emptyList()) }
val LocalMastery = compositionLocalOf<Map<String, MasteryEstimate>> { emptyMap() }
fun KnowledgeType.label() = when(this) { KnowledgeType.DOMAIN -> "领域"; KnowledgeType.TOPIC -> "专题"; KnowledgeType.CONCEPT -> "概念"; KnowledgeType.METHOD -> "具体方法"; KnowledgeType.CANDIDATE -> "待核对候选"; KnowledgeType.METHOD_GROUP -> "方法组（不评分）" }
private fun scoreLabel(s: Snapshot, p: KnowledgePoint, estimates: Map<String, MasteryEstimate>) =
    if(p.type != KnowledgeType.METHOD) p.type.label() else if(!s.preferences.memoryEnabled) "个人估计已关闭" else estimates[p.id]?.score?.let { "掌握估计 $it" } ?: "证据不足"

@Composable fun KnowledgeScreen(vm: StudyViewModel, s: Snapshot, open: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var parent by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<KnowledgePoint?>(null) }
    var archived by rememberSaveable { mutableStateOf(false) }
    var offset by remember(query,parent,archived) {mutableIntStateOf(0)}
    val manage=LocalKnowledgeManager.current; val estimates=LocalMastery.current;val tree=LocalKnowledgeTree.current
    val page=backgroundValue(KnowledgePage(),tree,query,parent,archived,offset) {tree.page(parent,query,archived,offset)}
    val counts=backgroundValue(emptyMap<String,Int>(),s.methodLinks,s.knowledgeLinks) {
        (s.methodLinks.filter {it.active}.map {it.methodId to it.itemId}+s.knowledgeLinks.filter {it.active}.map {it.knowledgeId to it.itemId}).distinct().groupingBy {it.first}.eachCount()
    }
    LazyPage {
        block("intro") {
            Text("把思路，放回合适的位置",style=MaterialTheme.typography.headlineSmall)
            Text("领域、概念与方法组用于整理；只有具体小方法显示未校准的工程估计。",style=MaterialTheme.typography.bodySmall)
            Button({manage(null,parent,null)},Modifier.fillMaxWidth()){Text("让 AI 整理知识结构")}
            Row {Switch(archived,{archived=it;parent=null});Text("查看归档与合并历史",Modifier.padding(12.dp))}
            OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),placeholder={Text("搜索名称或别名")},leadingIcon={Icon(Icons.Outlined.Search,null)},singleLine=true)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                if(parent!=null)TextButton({parent=tree.byId[parent]?.parentId;query=""}){Text("‹ 上一级")}
                Text(tree.byId[parent]?.name ?: if(archived) "历史节点" else "根节点",Modifier.weight(1f).padding(top=12.dp))
                TextButton({editing=KnowledgePoint(name="",parentId=parent,type=if(parent==null)KnowledgeType.DOMAIN else if(tree.byId[parent]?.type==KnowledgeType.METHOD_GROUP)KnowledgeType.METHOD else KnowledgeType.CONCEPT,source="用户建立")}){Text("新建")}
            }
        }
        if(page.nodes.isEmpty())block("empty"){EmptyState("这里还没有条目","知识库从空白开始。先收录一题或笔记并授权整理，或向 AI 明确描述要建立的结构；不会加载预设领域。")}
        items(page.nodes,key={it.id},contentType={it.type}) {p->
            Card(onClick={if(!archived && p.type !in setOf(KnowledgeType.METHOD,KnowledgeType.CANDIDATE)){parent=p.id;query=""}else open(p.id)}) {
                Column(Modifier.fillMaxWidth().padding(18.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(p.name,style=MaterialTheme.typography.titleMedium)
                    Text("${if(!p.active) "历史 · " else ""}${scoreLabel(s,p,estimates)} · ${counts[p.id] ?: 0}份直接关联资料",style=MaterialTheme.typography.bodySmall)
                    if(p.type !in setOf(KnowledgeType.METHOD,KnowledgeType.CANDIDATE) || archived)TextButton({open(p.id)}){Text("内容 / 来源 / 编辑移动")}
                }
            }
        }
        block("pagination"){Row {if(offset>0)TextButton({offset=(offset-100).coerceAtLeast(0)}){Text("上一页")};if(offset+100<page.total)TextButton({offset+=100}){Text("下一页")};Text("共${page.total}项",Modifier.padding(top=12.dp))}}
    }
    editing?.let {p->KnowledgeEditor(s,p,{editing=null}){edited->vm.action {vm.repo.change {Knowledge.edit(it,edited)};editing=null}}}
}

@Composable fun KnowledgeDetail(vm: StudyViewModel,s: Snapshot,point: KnowledgePoint,openItem:(String)->Unit,openKnowledge:(String)->Unit) {
    var tab by rememberSaveable(point.id) {mutableStateOf("概述")}; var edit by remember(point.id){mutableStateOf(false)}
    val estimates=LocalMastery.current; val index=LocalLibrary.current.index
    val manage=LocalKnowledgeManager.current
    val children=backgroundValue(emptyList<KnowledgePoint>(),s.knowledgePoints,point.id) {s.knowledgePoints.filter {it.active && (it.parentId==point.id || point.id in it.crossParents)}}
    val related=backgroundValue(emptyList<Item>(),s.items,s.methodLinks,s.knowledgeLinks,s.methodAttempts,point.id) {
        val ids=(s.methodLinks.filter {it.methodId==point.id && it.active}.map {it.itemId}+s.knowledgeLinks.filter {it.knowledgeId==point.id && it.active}.map {it.itemId}+s.methodAttempts.filter {a->(a.performances+a.history.flatMap {it.before}).any {it.methodId==point.id}}.map {it.itemId}).toSet()
        s.items.filter {it.id in ids && !it.archived}
    }
    val attempts=backgroundValue(emptyList<MethodAttempt>(),s.methodAttempts,point.id) {s.methodAttempts.filter {a->(a.performances+a.history.flatMap {it.before}).any {it.methodId==point.id}}.sortedByDescending {it.time}}
    LazyPage {
        block("heading") {
            if(!point.active) Text("已从活动树移除 · 历史身份与证据仍保留")
            TextButton({manage(null,point.id,null)}) { Text("让 AI 整理此处 / 继续说明") }
            Text(point.type.label(),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.secondary)
            Text(point.name,style=MaterialTheme.typography.headlineMedium)
            point.parentId?.let { parent -> TextButton({openKnowledge(parent)}) {Text("↑ ${s.knowledgePoints.find {it.id==parent}?.name ?: "父目录"}")} }
            Choices(listOf("概述","相关资料",if(point.type==KnowledgeType.METHOD) "掌握与记录" else "历史证据"),tab){tab=it}
        }
        when(tab) {
            "概述" -> {
                block("overview") {
                    SheetCard(if(point.type==KnowledgeType.METHOD) "适用条件与思路" else "内容与来源") {
                        if(point.concept.isNotBlank()) MathText(point.concept)
                        MathText(point.conditions.ifBlank {"适用条件尚待补充"})
                        if(point.methods.isNotBlank()) MathText(point.methods)
                        if(point.pitfalls.isNotBlank()) MathText("常见误用：${point.pitfalls}")
                        Text("${point.source} · ${if(point.confidence==Confidence.CONFIRMED) "内容已核对" else "内容待核验"}",style=MaterialTheme.typography.bodySmall)
                        if(point.aliases.isNotEmpty()) Text("别名：${point.aliases.joinToString("、")}")
                        if(point.type==KnowledgeType.CANDIDATE) Text("这只是归属候选，不参与评分。补齐条件与步骤后可编辑确认为方法。")
                        TextButton({edit=true}) {Text("编辑内容 / 类型 / 目录 / 交叉入口")}
                    }
                    KnowledgeArchiveActions(vm,s,point)
                    if(point.type in setOf(KnowledgeType.METHOD,KnowledgeType.METHOD_GROUP) && point.active) MethodStructureActions(vm,s,point)
                    if(point.supersededBy.isNotEmpty()) Text("此方法已拆分或合并，历史证据保留；拆分记录需逐条核对，未复制样本。")
                }
                items(children,key={it.id},contentType={it.type}) {child->
                    SheetCard(child.name) {Text(scoreLabel(s,child,estimates));TextButton({openKnowledge(child.id)}){Text("进入${child.type.label()}")}}
                }
                items(point.supersededBy,key={"redirect:$it"},contentType={"redirect"}) {id->TextButton({openKnowledge(id)}) {Text("后续方法：${s.knowledgePoints.find {it.id==id}?.name}")}}
            }
            "相关资料" -> {
                if(related.isEmpty()) block("empty") {EmptyState("还没有关联资料","在题目页选择涉及的方法；笔记与概念关联仍可编辑。")}
                items(related,key={it.id},contentType={it.kind}) {item->ItemCard(item){openItem(item.id)}}
            }
            else -> {
                if(!s.preferences.memoryEnabled) block("disabled") {EmptyState("个性化记忆已关闭","仍可浏览概念与题库。这里不计算个人数值。")}
                else if(point.type==KnowledgeType.METHOD) {
                    block("estimate") {MasteryPanel(estimates[point.id])}
                    items(attempts,key={it.id},contentType={"method-attempt"}) {a->MethodAttemptCard(vm,s,a,openItem)}
                    if(attempts.isEmpty()) block("empty-attempt") {Text("从相关题目的“实际方法表现”记录一次真实尝试。OCR确认与收录不会增加次数。")}
                } else {
                    items(attempts,key={"group-attempt:${it.id}"},contentType={"method-attempt"}) {a->MethodAttemptCard(vm,s,a,openItem)}
                    block("historical-label") {Text("原学习事件仅作历史依据；不为领域、专题或概念评分，也不平均子方法。")}
                    items(index.eventsByTopic[point.id].orEmpty(),key={it.id},contentType={"legacy-event"}) {e->
                        SheetCard(e.kind.label()){Text(e.detail);TextButton({openItem(e.itemId)}){Text("回到来源")};EventActions(vm,s,e)}
                    }
                }
            }
        }
    }
    if(edit) KnowledgeEditor(s,point,{edit=false}) {p->vm.action {vm.repo.change {require(it.knowledgePoints.first {node->node.id==p.id}.revision==p.revision){"节点在编辑期间已改变，请重新打开当前内容"};Knowledge.edit(it,p)};edit=false}}
}

@Composable fun NodePicker(s: Snapshot,title:String,types:Set<KnowledgeType>,close:()->Unit,choose:(KnowledgePoint)->Unit) {
    var query by remember {mutableStateOf("")}
    var offset by remember(query) {mutableIntStateOf(0)}
    val nodes=backgroundValue(emptyList<KnowledgePoint>(),s.knowledgePoints,query,types) {s.knowledgePoints.filter {it.type in types && it.active && (query.isBlank() || normalize(query) in normalize(it.name+it.aliases.joinToString()))}}
    AlertDialog(onDismissRequest=close,title={Text(title)},text={Column {Field(query,"搜索名称 / 别名",{query=it})
        LazyColumn(Modifier.heightIn(max=360.dp)) {items(nodes.drop(offset).take(100),key={it.id},contentType={it.type}){p->TextButton({choose(p)}) {Text("${p.name} · ${p.type.label()}")}}}
        Row {if(offset>0)TextButton({offset=(offset-100).coerceAtLeast(0)}){Text("上一页")};if(offset+100<nodes.size)TextButton({offset+=100}){Text("下一页")};Text("共${nodes.size}项")}
    }},confirmButton={TextButton(close){Text("关闭")}})
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun KnowledgeEditor(s:Snapshot,original:KnowledgePoint,close:()->Unit,save:(KnowledgePoint)->Unit) {
    var p by remember(original.id){mutableStateOf(original)};var aliases by remember {mutableStateOf(original.aliases.joinToString("，"))};var picker by remember {mutableStateOf("")}
    var pending by remember(original.id){mutableStateOf<KnowledgePoint?>(null)}
    val existing=s.knowledgePoints.any {it.id==original.id}
    val impact=backgroundValue(0 to 0,s.knowledgeLinks,s.methodLinks,s.methodAttempts,original.id) {
        (s.knowledgeLinks.filter {it.knowledgeId==original.id}.map {it.itemId}+s.methodLinks.filter {it.methodId==original.id}.map {it.itemId}).distinct().size to
            s.methodAttempts.count {a->(a.performances+a.history.flatMap {it.before}).any {it.methodId==original.id}}
    }
    ModalBottomSheet(onDismissRequest=close) {Page {
        Text("编辑知识体系",style=MaterialTheme.typography.titleLarge)
        Field(p.name,"规范名称",{p=p.copy(name=it)});Field(aliases,"别名（逗号分隔、精确匹配）",{aliases=it})
        val types=if(s.knowledgePoints.none {it.id==p.id}) KnowledgeType.entries else if(original.type==KnowledgeType.CANDIDATE) listOf(KnowledgeType.CANDIDATE,KnowledgeType.METHOD,KnowledgeType.CONCEPT) else listOf(original.type)
        Choices(types.map {it.label()},p.type.label()){label->p=p.copy(type=types.first {it.label()==label})}
        Text("父目录：${s.knowledgePoints.find {it.id==p.parentId}?.name ?: "根目录"}")
        if(p.type!=KnowledgeType.DOMAIN) Row {TextButton({picker="parent"}){Text("选择 / 移动目录")};TextButton({p=p.copy(parentId=null)}){Text("移到根目录")}}
        if(p.type!=KnowledgeType.DOMAIN) TextButton({picker="cross"}) {Text("增加交叉入口（共享同一方法）")}
        p.crossParents.forEach {id->TextButton({p=p.copy(crossParents=p.crossParents-id)}) {Text("移除入口：${s.knowledgePoints.find {it.id==id}?.name}")}}
        Field(p.chapter,"原章节标记（保留历史）",{p=p.copy(chapter=it)})
        Field(p.concept,"概念 / 内容",{p=p.copy(concept=it)},3);Field(p.conditions,"适用条件",{p=p.copy(conditions=it)},3)
        Field(p.methods,"步骤 / 辨识线索",{p=p.copy(methods=it)},3);Field(p.pitfalls,"常见误用",{p=p.copy(pitfalls=it)},2);Field(p.source,"来源 / 待核对说明",{p=p.copy(source=it)},2)
        Row {Checkbox(p.confidence==Confidence.CONFIRMED,{p=p.copy(confidence=if(it) Confidence.CONFIRMED else Confidence.PENDING)});Text("已核对内容（不计学习强化）",Modifier.padding(top=12.dp))}
        Button({val edited=p.copy(aliases=tags(aliases),parentId=if(p.type==KnowledgeType.DOMAIN) null else p.parentId,crossParents=if(p.type==KnowledgeType.DOMAIN) emptyList() else p.crossParents);if(existing)pending=edited else save(edited)},Modifier.fillMaxWidth()){Text(if(existing) "预览并确认保存" else "保存")}
    }}
    if(picker.isNotBlank()) NodePicker(s,"选择组织目录",setOf(KnowledgeType.DOMAIN,KnowledgeType.TOPIC,KnowledgeType.CONCEPT,KnowledgeType.METHOD_GROUP),{picker=""}) {node->
        p=if(picker=="parent") p.copy(parentId=node.id,crossParents=p.crossParents-node.id) else p.copy(crossParents=(p.crossParents+node.id).distinct());picker=""
    }
    pending?.let {edited->Confirm("确认保存对「${original.name}」的修改？","名称：${original.name} → ${edited.name}\n角色：${original.type.label()} → ${edited.type.label()}\n父级：${s.knowledgePoints.find {it.id==original.parentId}?.name ?: "根"} → ${s.knowledgePoints.find {it.id==edited.parentId}?.name ?: "根"}\n直接关联${impact.first}份资料、历史涉及${impact.second}条尝试。将保存表单中的全部内容与入口；保留原身份和记录，不增加学习次数。",{pending=null}) {save(edited);pending=null}}
}
