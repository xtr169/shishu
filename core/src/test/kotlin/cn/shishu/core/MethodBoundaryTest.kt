package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone

class MethodBoundaryTest {
    private val m=MethodCatalog.id("endpoint");private val n=MethodCatalog.id("homogenize");private val t=1_700_000_000_000L
    private fun base()=LegacyMethodFixture.snapshot(Snapshot(items=(0..4).map {Item(title="合成题$it",text="条件$it")}))
    private fun append(s:Snapshot,index:Int,day:Long,outcome:MethodOutcome=MethodOutcome.SUCCESS)=MethodLearning.record(s,s.items[index].id,
        listOf(MethodPerformance(m,outcome,basis=AttemptBasis.WORK_SHOWN,evidence="实际过程")),"实际过程",t+day*Mastery.DAY)
    @Test fun fullVerticalLifecycleWithVirtualTimeReinforcementReviewCorrectionAndRemoval() {
        val empty=base();assertNull(Mastery.estimate(empty,m,t)!!.score)
        val two=append(append(empty,0,0),1,2);val before=Mastery.estimate(two,m,t+2*Mastery.DAY)!!
        val offline=Mastery.estimate(two,m,t+5*Mastery.DAY)!!;assertTrue(offline.score!!<before.score!!)
        var s=append(two,2,5);val reinforced=Mastery.estimate(s,m,t+5*Mastery.DAY)!!
        assertTrue(reinforced.halfLife!!>before.halfLife!!)
        assertTrue(Mastery.decay(60.0,3.0,reinforced.halfLife)>Mastery.decay(60.0,3.0,before.halfLife))
        val a=s.methodAttempts.last();s=Dialogues.open(s,a.itemId);val d=s.dialogues.single();val f=d.fields.single {it.attemptId==a.id}
        s=Dialogues.unlock(s,d.id,f.id);s=Dialogues.edit(s,d.id,f.id,f.value.copy(performances=f.value.performances.map {it.copy(methodId=n)}))
        s=Dialogues.apply(s,d.id,newId(),s.dialogues.single().revision,setOf(f.id));Validation.snapshot(s)
        val corrected=Mastery.estimate(s,m,t+5*Mastery.DAY)!!
        assertEquals(offline,corrected);assertEquals(before.halfLife,corrected.halfLife)
        assertNull(Mastery.estimate(s,n,t+5*Mastery.DAY)!!.score)
        s=MethodLearning.exclude(s,s.methodAttempts.first().id,true)
        assertNull(Mastery.estimate(s,m,t+5*Mastery.DAY)!!.score);assertNull(Mastery.estimate(s,m,t+5*Mastery.DAY)!!.halfLife)
    }
    @Test fun addedAttemptInvalidatesOldDialogueAndReopeningBindsCurrentSet() {
        var s=append(base(),0,0);s=Dialogues.open(s,s.items.first().id);val d=s.dialogues.single()
        s=append(s,0,2);assertFalse(Dialogues.current(s,d.copy(contextEpoch=s.preferences.contextEpoch)))
        s=Dialogues.open(s,s.items.first().id,analysisId=s.analyses.single().id)
        assertEquals(2,s.dialogues.last().fields.count {it.kind==ReviewKind.METHOD_ATTEMPT});assertTrue(Dialogues.current(s,s.dialogues.last()))
    }
    @Test fun unconfirmedAndStaleAiSourcesCannotScoreButUnrelatedManualHistorySurvives() {
        var s=append(append(base(),0,0),1,2);val e=s.methodAttempts.last()
        val pending=s.copy(methodAttempts=s.methodAttempts.map {if(it.id==e.id)it.copy(performances=it.performances.map {p->p.copy(confirmed=false)})else it})
        assertNull(Mastery.estimate(pending,m,t+3*Mastery.DAY)!!.score)
        val a=ItemAnalysis(itemId=e.itemId,inputVersion=1,taskId=newId(),confidence=Confidence.SUPPORTED)
        s=s.copy(analyses=listOf(a),methodAttempts=s.methodAttempts.map {if(it.id==e.id)it.copy(analysisId=a.id,origin=EvidenceOrigin.AI_INFERENCE)else it})
        assertNotNull(Mastery.estimate(s,m,t+3*Mastery.DAY)!!.score)
        s=s.saveItem(s.item(e.itemId).copy(text="新版本"));assertNull(Mastery.estimate(s,m,t+3*Mastery.DAY)!!.halfLife)
        assertEquals(1,Mastery.estimate(s,m,t+3*Mastery.DAY)!!.steps.size)
    }
    @Test fun duplicateContentAndSameAttemptCannotInflateEvidence() {
        var s=append(base(),0,0);val copy=Item(title="再次导入",text=s.items.first().text)
        s=s.saveItem(copy);s=MethodLearning.record(s,copy.id,listOf(MethodPerformance(m,MethodOutcome.SUCCESS,basis=AttemptBasis.WORK_SHOWN,evidence="过程")),"过程",t+1)
        assertEquals(1,Mastery.estimate(s,m,t+Mastery.DAY)!!.steps.size)
        assertNull(Mastery.estimate(s,m,t+Mastery.DAY)!!.score)
    }
    @Test fun timezoneChangesDoNotChangeReplayAndClockRoundTripIsStable() {
        val old=TimeZone.getDefault();val s=append(append(base(),0,0),1,2)
        try {TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));val a=Mastery.all(s,t+3*Mastery.DAY)
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));assertEquals(a,Mastery.all(s,t+3*Mastery.DAY))
            Mastery.all(s,t-1);assertEquals(a,Mastery.all(s,t+3*Mastery.DAY))
        }finally{TimeZone.setDefault(old)}
    }
    @Test fun invalidGraphAliasesAndConceptAttemptsAreRejected() {
        val s=base();val p=s.knowledgePoints.first {it.id==m}
        assertThrows(IllegalArgumentException::class.java){Knowledge.edit(s,p.copy(parentId=newId()))}
        assertEquals(null, Knowledge.edit(s,p.copy(parentId=null)).knowledgePoints.first { it.id==p.id }.parentId)
        assertThrows(IllegalArgumentException::class.java){Knowledge.edit(s,p.copy(aliases=listOf("齐次化")))}
        assertThrows(IllegalArgumentException::class.java){MethodLearning.record(s,s.items.first().id,listOf(MethodPerformance(MethodCatalog.id("derivative"),MethodOutcome.BLOCKED,evidence="不是方法")))}
        assertThrows(IllegalArgumentException::class.java){Knowledge.edit(s,s.knowledgePoints.first {it.id==MethodCatalog.id("derivative")}.copy(crossParents=listOf(MethodCatalog.id("parameter"))))}
    }
    @Test fun reviewUsesCurrentMethodStateAndBudgetWithoutCreatingDueDates() {
        val s=append(append(base(),0,0,MethodOutcome.BLOCKED),1,2)
        val choices=ReviewPlanner.choose(s,5,time=t+4*Mastery.DAY)
        assertEquals(1,choices.size);assertTrue(choices.single().reason.contains("具体方法"))
        assertTrue(s.items.all {it.deferredUntil==0L});assertTrue(s.reviews.isEmpty())
        val disabled=s.copy(preferences=s.preferences.copy(memoryEnabled=false))
        assertTrue(ReviewPlanner.choose(disabled,15,time=t+4*Mastery.DAY).none {it.reason.contains("掌握估计")})
    }
}
