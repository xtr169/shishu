package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test

class MethodMasteryTest {
    private val method = MethodCatalog.id("endpoint")
    private val other = MethodCatalog.id("homogenize")
    private val baseTime = 1_700_000_000_000L
    private fun base() = LegacyMethodFixture.snapshot(Snapshot(items = (0..20).map { Item(title="合成题$it",text="不同的合成条件$it") }))
    private fun add(s: Snapshot, i: Int, day: Double, outcome: MethodOutcome = MethodOutcome.SUCCESS,
        help: Assistance = Assistance.INDEPENDENT, basis: AttemptBasis = AttemptBasis.WORK_SHOWN, m: String = method): Snapshot =
        MethodLearning.record(s, s.items[i].id, listOf(MethodPerformance(m,outcome,help,basis,"具体作答")), "具体作答",baseTime+(day*Mastery.DAY).toLong())
    @Test fun conceptsAndUploadsNeverScore() {
        val s = base(); val a = Mastery.all(s,baseTime)
        assertNull(a[MethodCatalog.id("derivative")]); assertNull(a[method]!!.score)
        assertNull(Mastery.estimate(add(s,0,0.0),method,baseTime)!!.score)
    }
    @Test fun spacedReinforcementSlowsDecayWithoutScoringAlternatives() {
        var s = add(add(base(),0,0.0),1,1.0)
        val first = Mastery.estimate(s,method,baseTime+Mastery.DAY)!!
        s = add(add(s,2,4.0),3,10.0)
        val next = Mastery.estimate(s,method,baseTime+10*Mastery.DAY)!!
        assertNotNull(first.score); assertTrue(next.halfLife!! > first.halfLife!!)
        assertNull(Mastery.estimate(s,other,baseTime+10*Mastery.DAY)!!.score)
        assertTrue(Mastery.decay(60.0,5.0,next.halfLife) > Mastery.decay(60.0,5.0,first.halfLife))
    }
    @Test fun clicksSolutionOcrAndCalculationCannotTrainStability() {
        var s = add(base(),0,0.0)
        repeat(20) { s=add(s,0,0.001*(it+1)) }
        s=add(s,1,2.0,help=Assistance.SOLUTION); s=add(s,2,3.0,outcome=MethodOutcome.CALCULATION_SLIP)
        val a=Mastery.estimate(s,method,baseTime+5*Mastery.DAY)!!
        assertNull(a.score); assertEquals(1,a.steps.size)
    }
    @Test fun hintsAndSelfReportsHaveLessWeight() {
        val strong=add(add(base(),0,0.0),1,3.0)
        val hint=add(add(base(),0,0.0),1,3.0,help=Assistance.HINT)
        val self=add(add(base(),0,0.0),1,3.0,basis=AttemptBasis.SELF_REPORT)
        val time=baseTime+3*Mastery.DAY
        assertTrue(Mastery.estimate(strong,method,time)!!.halfLife!! > Mastery.estimate(hint,method,time)!!.halfLife!!)
        assertTrue(Mastery.estimate(strong,method,time)!!.halfLife!! > Mastery.estimate(self,method,time)!!.halfLife!!)
    }
    @Test fun correctionPreservesAttemptTimeAndReplaysBothParameters() {
        val s=add(add(base(),0,0.0),1,3.0)
        val e=s.methodAttempts.last()
        val changed=MethodLearning.revise(s,e.id,e.performances.map { it.copy(methodId=other) },"归属纠正")
        assertEquals(e.time,changed.methodAttempts.last().time)
        assertNull(Mastery.estimate(changed,method,baseTime+4*Mastery.DAY)!!.halfLife)
        assertNull(Mastery.estimate(changed,other,baseTime+4*Mastery.DAY)!!.score)
        assertEquals(1,changed.methodAttempts.last().history.size)
        assertEquals(s,MethodLearning.record(s,s.items[1].id,e.performances,e.work,e.time,e.id))
    }
    @Test fun exclusionsDeletionAndDisabledMemoryHaveNoResidualStability() {
        val s=add(add(base(),0,0.0),1,3.0); val e=s.methodAttempts.last()
        for(n in listOf(MethodLearning.exclude(s,e.id),MethodLearning.exclude(s,e.id,true),s.deleteItem(e.itemId))) {
            assertNull(Mastery.estimate(n,method,baseTime+4*Mastery.DAY)!!.halfLife)
        }
        assertTrue(Mastery.all(s.copy(preferences=s.preferences.copy(memoryEnabled=false))).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { MethodLearning.revise(MethodLearning.exclude(s,e.id),e.id,e.performances,"复活") }
    }
    @Test fun manyDifficultiesAreNotErasedByOneSuccess() {
        var s=base(); repeat(12) { s=add(s,it,it.toDouble(),MethodOutcome.BLOCKED) }
        s=add(s,12,13.0)
        val a=Mastery.estimate(s,method,baseTime+13*Mastery.DAY)!!
        assertTrue(a.score!! < 50); assertEquals(12,a.unresolved)
    }
    @Test fun oneFailureCannotEraseLongHistoryAndStabilityIsBounded() {
        var s=base(); repeat(120) { s=add(s,it%20,it*3.0) }
        val a=Mastery.estimate(s,method,baseTime+357*Mastery.DAY)!!
        s=add(s,20,358.0,MethodOutcome.BLOCKED)
        val b=Mastery.estimate(s,method,baseTime+358*Mastery.DAY)!!
        assertTrue(a.halfLife!! <= Mastery.MAX_H); assertTrue(b.halfLife!! >= a.halfLife*0.89)
        assertTrue(b.score!! > a.score!!-20); assertTrue(b.score in 0..95)
    }
    @Test fun clockRollbackFutureOfflineAndCurveAreFiniteAndDeterministic() {
        val s=add(add(base(),0,0.0),1,3.0); val t=baseTime+3*Mastery.DAY
        assertNull(Mastery.estimate(s,method,baseTime-1)!!.score)
        val now=Mastery.estimate(s,method,t)!!; val later=Mastery.estimate(s,method,t+Mastery.DAY)!!
        assertTrue(later.score!! <= now.score!!)
        assertEquals(0,Mastery.estimate(s,method,Long.MAX_VALUE)!!.score)
        assertEquals(now,Mastery.estimate(s.copy(methodAttempts=s.methodAttempts.reversed()),method,t))
        assertTrue(now.curve().all { it.value.isFinite() && it.value in 0.0..100.0 }); assertTrue(now.curve().any { it.future })
        assertEquals(60.0,Mastery.decay(60.0,-1.0,3.0),0.0)
        assertThrows(IllegalArgumentException::class.java) { Mastery.all(s.copy(masteryVersion=Mastery.VERSION + 1)) }
    }
    @Test fun catalogPathsAliasesCrossEntryAndMovingKeepIdentity() {
        val s=base(); val p=s.knowledgePoints.first { it.id==method }
        val changed=Knowledge.edit(s,p.copy(name="端点取值策略",aliases=listOf("端点效应"),parentId=MethodCatalog.id("algebra"),crossParents=listOf(MethodCatalog.id("parameter"))))
        assertEquals(method,MethodCatalog.resolve(changed.knowledgePoints,"端点效应")!!.id)
        MethodCatalog.validate(changed)
        assertThrows(IllegalArgumentException::class.java) { Knowledge.edit(changed,changed.knowledgePoints.first { it.id==MethodCatalog.id("parameter") }.copy(parentId=method)) }
        assertThrows(IllegalArgumentException::class.java) { Knowledge.edit(changed,changed.knowledgePoints.first { it.id==MethodCatalog.id("derivative") }.copy(parentId=MethodCatalog.id("parameter"))) }
    }
    @Test fun migrationRetainsConceptsEventsAndAmbiguousLabelsAsCandidates() {
        val p=KnowledgePoint(name="旧卡片",concept="保留用户正文",userEdited=true)
        val item=Item(title="旧题",methods=listOf("端点效应","模糊技巧")); val e=LearningEvent(itemId=item.id,kind=EvidenceKind.STUCK,detail="旧卡点",topicIds=listOf(p.id))
        val next=Migrations.upgrade(Snapshot(schema=4,knowledgePoints=listOf(p),items=listOf(item),events=listOf(e)))
        assertEquals(7, next.schema); assertEquals(e,next.events.single()); assertEquals(p.concept,next.knowledgePoints.first { it.id==p.id }.concept)
        assertEquals(KnowledgeType.CANDIDATE,MethodCatalog.resolve(next.knowledgePoints,"模糊技巧")!!.type)
        assertEquals(2,next.methodLinks.size); assertTrue(next.methodAttempts.isEmpty()); Validation.snapshot(next)
    }
    @Test fun projectionIgnoresMessageDeltasAndPreservesCounterfactuals() {
        val s=add(add(base(),0,0.0),1,2.0); val p=MasteryProjector(); val index=p.update(s)
        repeat(100) { assertSame(index,p.update(s.copy(messages=listOf(Message(role="assistant",text="$it"))))) }
        assertEquals(1,p.builds)
        val before=Mastery.estimate(s,method,baseTime+5*Mastery.DAY)
        assertEquals(before,Mastery.estimate(add(s,2,4.0,m=other),method,baseTime+5*Mastery.DAY))
    }
}
