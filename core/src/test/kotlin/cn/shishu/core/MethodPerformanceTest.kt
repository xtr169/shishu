package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.system.measureTimeMillis

class MethodPerformanceTest {
    @Test fun syntheticLargeLibraryProjectsOffUiWithoutMessageInvalidation() {
        val base=1_600_000_000_000L
        val domain=KnowledgePoint(name="合成领域",type=KnowledgeType.DOMAIN)
        val methods=(0 until 500).map {KnowledgePoint(name="合成方法$it",type=KnowledgeType.METHOD,parentId=domain.id)}
        val items=(0 until 5000).map {Item(title="合成题$it",text="独立合成条件$it")}
        val attempts=(0 until 10000).map {n->MethodAttempt(itemId=items[n%items.size].id,inputVersion=1,time=base+(n/500)*Mastery.DAY,
            sampleKey="synthetic:$n",performances=listOf(MethodPerformance(methods[n%500].id,if(n%4==0)MethodOutcome.BLOCKED else MethodOutcome.SUCCESS,evidence="合成表现")))}
        val s=Snapshot(items=items,knowledgePoints=methods+domain,methodAttempts=attempts);val p=MasteryProjector();var estimates=emptyMap<String,MasteryEstimate>()
        val build=measureTimeMillis {val index=p.update(s);estimates=index.at(base+30*Mastery.DAY)}
        val delta=measureTimeMillis {repeat(100) {p.update(s.copy(messages=listOf(Message(role="assistant",text="delta$it"))))}}
        assertEquals(1,p.builds);assertEquals(500,estimates.size);assertTrue(estimates.values.all {it.score in 0..100})
        val time=measureTimeMillis {p.update(s).at(base+31*Mastery.DAY)}
        assertEquals(10000,s.methodAttempts.size)
        println("Synthetic mastery: 5000 items / 500 methods / 10000 attempts; build+replay=${build}ms; 100 deltas=${delta}ms, rebuilds=0; time projection=${time}ms. Host JVM, not phone FPS.")
    }
}
