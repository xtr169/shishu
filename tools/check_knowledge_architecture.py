#!/usr/bin/env python3
"""Wiring guard only. Behavioral, HTTP, persistence and graph checks live in :core:test."""
from pathlib import Path
root=Path(__file__).resolve().parent.parent
core=root/'core/src/main/kotlin/cn/shishu/core'
app=root/'app/src/main/java/cn/shishu/study'
worker=(app/'background/StudyWorker.kt').read_text()
repo=(app/'data/StudyRepository.kt').read_text()
queue=(core/'TaskQueue.kt').read_text()
engine=(core/'KnowledgeChanges.kt').read_text()
analysis=(core/'AnalysisPipeline.kt').read_text()
ui=(app/'ui/KnowledgeManagement.kt').read_text()
for source in list(core.glob('*.kt'))+list(app.rglob('*.kt')):
    text=source.read_text()
    assert 'val seeds' not in text and 'id("unclassified")' not in text and 'include(seed)' not in text
assert 'KnowledgeRequests.run(s, task, api, key, delta)' in worker
assert 'AnalysisPipeline.request(s, task, api, key, images, delta)' in worker
assert 'KnowledgeRequests.finish' in (core/'TaskResults.kt').read_text()
assert 'KnowledgeChanges.receive' in analysis and 'KnowledgeChanges.apply' in analysis
assert 'confirmed && next.preferences.memoryEnabled' in analysis
assert 'CatalogState.reconcile' in queue and 'task.catalogRevision == s.catalogRevision' in queue
assert 'task.knowledgeSources.all' in queue and 'TaskQueue.validInput' in (core/'KnowledgeRequests.kt').read_text()
assert 'db.withTransaction' in repo and 'commit(transform(mutable.value))' in repo and 'MIGRATION_5_6' in repo
assert 'KnowledgeRestoration.prepare' in repo
assert 'KnowledgeRequests.revise(it,proposal.id,request)' in ui and 'KnowledgeActions.accept' in ui and 'KnowledgeActions.reject' in ui
assert 'previousId=previous.id' in (core/'KnowledgeRequests.kt').read_text()
intake = (core/'IntakeAnalysis.kt').read_text()
assert 'Intakes.finish(s, session)' in queue and 'IntakeAnalysis.apply' in analysis
assert 'KnowledgeChanges.receive' in intake and 'KnowledgeChanges.preview' in intake and 'KnowledgeChanges.apply' in intake
assert 'IntakeBodies.adopt' in intake and 'IntakeDirectory.waiting' in engine
bodies = (core/'IntakeBodies.kt').read_text()
assert 'bodyConfidence' in bodies and 'part.boundaryClear' in bodies and 'batch.current(target)' in bodies and 'IntakeDirectory.apply' in (core/'KnowledgeActions.kt').read_text()
assert 'AnalysisPipeline.' not in (core/'KnowledgeActions.kt').read_text()
for page in (app/'ui').glob('*.kt'):
    for old in ['LocalKnowledgeManager', 'KnowledgeRequests.enqueue', '让 AI 整理', 'vm.ai.analyze', 'NavigationBarItem(']:
        assert old not in page.read_text(), (page.name,old)
assert 'repo.saveBodies' in (app/'ui/IntakeScreens.kt').read_text() and 'IntakeBodies.saveBodies' in repo
assert 'KnowledgeChanges.preview' in ui and 'backgroundValue' in ui and 'items(after,key=' in ui
assert 'ChildMethodAction' in (app/'ui/MethodUi.kt').read_text()
assert 'KnowledgeTreeProjector' in (app/'StudyViewModel.kt').read_text()
assert 'KnowledgeType.METHOD_GROUP' in engine and 'KnowledgeOperation.MERGE' in engine
assert 'MAX_CHANGES = 40' in engine and 'MAX_NODES = 200' in engine and 'MAX_DEPTH = 32' in engine
assert 'KnowledgeChanges' not in (core/'Agent.kt').read_text()
assert 'propose_knowledge_changes' not in (core/'Agent.kt').read_text()
for row in ['catalog_revision','knowledge_proposal','knowledge_history','intake']:
    assert row in (core/'RecordCodec.kt').read_text()
assert 'knowledge.md' in (root/'tools/inspect_apk.py').read_text()
print('PASS: empty runtime catalog, dedicated JSON task, common atomic planner, independent confirmation, current-state guards, native bounded UI and schema7 receipt persistence; not Android runtime validation')
