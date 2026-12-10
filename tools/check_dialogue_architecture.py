#!/usr/bin/env python3
"""Static review wiring guard. Domain and HTTP behavior is exercised by :core:test."""
from pathlib import Path
root = Path(__file__).resolve().parent.parent
core = root / 'core/src/main/kotlin/cn/shishu/core'
app = root / 'app/src/main/java/cn/shishu/study'
worker = (app / 'background/StudyWorker.kt').read_text()
queue = (core / 'TaskQueue.kt').read_text()
request = (core / 'ReviewRequest.kt').read_text()
ui = (app / 'ui/ReviewScreen.kt').read_text()
assert 'TaskKind.REVIEW ->' in worker and 'ReviewRequest.run' in worker
assert request.count('api.complete(') == 1 and 'Prompts.forTask(TaskKind.REVIEW)' in request
assert 'ImageInputs.sources' in request and 'OutputPolicy.CONTEXT_CHARS' in request
assert 'task.dialogueRevision' in queue and 'Dialogues.current' in queue
assert 'maxAttempts = 1' in (core / 'ReviewDialogue.kt').read_text()
repo = (app / 'data/StudyRepository.kt').read_text()
assert 'ReviewConfirmation.freeze(d, selection)' in ui and 'vm.repo.applyReview(request)' in ui and 'receipt.summary()' in ui
assert 'suspend fun applyReview' in repo and 'request.submit({ mutable.value }, ::commit)' in repo
assert 'Dialogues.apply(' in (core / 'ReviewConfirmation.kt').read_text() and 'Dialogues.send' in ui and 'Dialogues.unlock' in ui
assert 'items(rows, key =' in ui and 'items(turns, key =' in ui and 'backgroundValue' in ui
assert 'AnalysisPipeline.confirm(' not in (app / 'ui/TaskScreen.kt').read_text()
assert 's.dialogues.none { it.sourceTaskId == id }' in (core / 'AnalysisPipeline.kt').read_text()
assert 'MIGRATION_3_4' in (app / 'data/StudyRepository.kt').read_text()
print('PASS: source-bound review, one request per send, shared crop path, separate explicit apply, lazy UI and schema4 wiring (not device verification)')
