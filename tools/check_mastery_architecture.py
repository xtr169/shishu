#!/usr/bin/env python3
"""Static wiring only; numerical/HTTP/backup behavior is covered by core JVM tests."""
from pathlib import Path
root = Path(__file__).resolve().parent.parent
core = root / 'core/src/main/kotlin/cn/shishu/core'
app = root / 'app/src/main/java/cn/shishu/study'
vm = (app / 'StudyViewModel.kt').read_text()
ui = (app / 'ui/MethodUi.kt').read_text()
knowledge = (app / 'ui/KnowledgeScreens.kt').read_text()
model = (core / 'MethodMastery.kt').read_text()
review = (core / 'ReviewDialogue.kt').read_text()
assert 'MasteryProjector' in vm and 'Dispatchers.Default' in vm and 'delay(60_000)' in vm and 'WhileSubscribed' in vm
assert 'Canvas(' in ui and 'PathEffect.dashPathEffect' in ui and '真实作答记录时刻' in ui
assert 'MasteryPanel' in knowledge and 'KnowledgeType.METHOD' in knowledge
assert 'index.assessments' not in knowledge and 'TopicState' not in knowledge
assert 'MethodLearning.record' in ui and 'MethodLearning.revise' in ui and 'MethodLearning.exclude' in ui
assert 'KnowledgeOperation.MERGE' in ui and 'KnowledgeActions.propose' in ui and 'MethodCatalog.split' in ui
assert 'MethodLearning.validateAttempt' in review and 'p.basis == field.value.performances[i].basis' in review
assert 'attemptRevision' in review and 's.preferences.memoryEnabled' in review
assert 'MethodLearning.revise' in (core / 'ReviewApply.kt').read_text()
assert 'MIGRATION_5_6' in (app / 'data/StudyRepository.kt').read_text()
assert all(kind in (core / 'RecordCodec.kt').read_text() for kind in ['method_attempt','method_link','mastery_version'])
assert 'score:' not in model.split('object Mastery')[0] and 'halfLife:' not in model.split('object Mastery')[0]
print('PASS: typed methods, source-only attempts, native curve, bounded foreground projection, restricted corrections and schema6 wiring (not device verification)')
