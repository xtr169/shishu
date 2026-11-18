package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test

class MethodNavigationTest {
    private val method=MethodCatalog.id("endpoint")
    private fun base()=Migrations.upgrade(Snapshot(schema=4))
    @Test fun canonicalIdsBecomeReadableLabelsAndRenameRetainsManualAndAiProvenance() {
        val item=Item(title="合成资料",methods=listOf(method),aiMethods=listOf(method))
        var s=Knowledge.sync(base().copy(items=listOf(item)),item.id)
        assertEquals(listOf("端点效应"),s.item(item.id).methods);assertEquals(s.item(item.id).methods,s.item(item.id).aiMethods)
        val p=s.knowledgePoints.first {it.id==method};s=Knowledge.edit(s,p.copy(name="端点取值核验",aliases=listOf("端点效应")))
        assertEquals(listOf("端点取值核验"),s.item(item.id).methods);assertEquals(s.item(item.id).methods,s.item(item.id).aiMethods)
        val again=Knowledge.sync(s,item.id);assertEquals(s.knowledgePoints.size,again.knowledgePoints.size)
        assertEquals(listOf(method),again.methodLinks.map {it.methodId})
    }
    @Test fun manualLinksAreSearchableByNameAliasIdAndParentForReview() {
        val item=Item(title="合成题",text="问题条件")
        val s=MethodCatalog.link(base().copy(items=listOf(item)),item.id,method,true)
        val index=LibraryIndex(LibraryInputs(s))
        assertEquals(item.id,index.search(SearchFilter(method="端点效应")).single().item.id)
        assertEquals(item.id,index.search(SearchFilter(method=method)).single().item.id)
        assertEquals(item.id,s.search(SearchFilter(method="端点效应")).single().id)
        assertEquals(item.id,s.search(SearchFilter(query="端点效应")).single().id)
        assertEquals(item.id,ReviewPlanner.choose(s,5,"端点效应").single().item.id)
        assertEquals(item.id,ReviewPlanner.choose(s,5,method).single().item.id)
        assertEquals(item.id,ReviewPlanner.choose(s,5,"导数").single().item.id)
    }
    @Test fun attributionRevisionCreatesNewNavigationWithoutChangingAttemptTime() {
        val item=Item(title="合成题",text="条件");var s=base().copy(items=listOf(item))
        s=MethodLearning.record(s,item.id,listOf(MethodPerformance(method,MethodOutcome.BLOCKED,evidence="自述使用此方法")))
        val a=s.methodAttempts.single();val target=MethodCatalog.id("homogenize")
        s=MethodLearning.revise(s,a.id,a.performances.map {it.copy(methodId=target)},"实际方法订正")
        assertEquals(a.time,s.methodAttempts.single().time)
        assertEquals(item.id,LibraryIndex(LibraryInputs(s)).search(SearchFilter(method="齐次化")).single().item.id)
    }
    @Test fun mergedMethodOldIdAndAliasResolveToOneAssessmentIdentity() {
        val other=MethodCatalog.id("homogenize");var s=MethodCatalog.merge(base(),other,method)
        s=Knowledge.edit(s,s.knowledgePoints.first {it.id==method}.copy(conditions="合并后仍可编辑条件"))
        assertEquals(method,MethodCatalog.resolve(s.knowledgePoints,other)!!.id)
        assertEquals(method,MethodCatalog.resolve(s.knowledgePoints,"齐次化")!!.id)
        val item=Item(title="合成资料",methods=listOf(other,"齐次化"))
        val synced=Knowledge.sync(s.copy(items=listOf(item)),item.id)
        assertEquals(listOf("端点效应"),synced.item(item.id).methods)
        assertEquals(listOf(method),synced.methodLinks.map {it.methodId});Validation.snapshot(synced)
    }

    @Test fun denseCrossEntryDagIsValidatedOncePerNodeAndDeepLegacyPathsSurvive() {
        val root=KnowledgePoint(name="合成根",type=KnowledgeType.DOMAIN)
        val nodes=mutableListOf(root);var layer=listOf(root)
        repeat(12) {depth->
            layer=(0 until 10).map {i->KnowledgePoint(name="合成目录$depth-$i",type=KnowledgeType.TOPIC,parentId=layer.first().id,crossParents=layer.drop(1).map {it.id})}.also {nodes+=it}
        }
        var last=root
        repeat(60) {i->last=KnowledgePoint(name="旧概念$i",parentId=last.id).also {nodes+=it}}
        MethodCatalog.validate(Snapshot(knowledgePoints=nodes))
        val bad=nodes.map {if(it.id==layer.first().id)it.copy(crossParents=it.crossParents+it.id)else it}
        assertThrows(IllegalArgumentException::class.java){MethodCatalog.validate(Snapshot(knowledgePoints=bad))}
    }

}
