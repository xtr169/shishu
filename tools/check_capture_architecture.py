#!/usr/bin/env python3
"""Static wiring checks only; host domain/pixel/HTTP tests live in :core:test."""
from pathlib import Path
root = Path(__file__).resolve().parent.parent
app = root / 'app/src/main/java/cn/shishu/study'
core = root / 'core/src/main/kotlin/cn/shishu/core'
queue = (core / 'TaskQueue.kt').read_text()
ui = (app / 'ui/StudyApp.kt').read_text()
vm = (app / 'StudyViewModel.kt').read_text()
worker = (app / 'background/StudyWorker.kt').read_text()
images = (app / 'background/TaskImages.kt').read_text()
repo = (app / 'data/StudyRepository.kt').read_text()
assert 'Captures.blocked' in queue and 'WAITING_CAPTURE' in queue
assert 'ImagePayloads.encode' in images and 'BitmapFactory' not in images
assert worker.count('TaskImages.imageData') == 3  # organization, review, and all vision tutoring/retries
assert 'AnalysisPipeline.request(s, task, api, key, images, delta)' in worker
analysis = (core / 'AnalysisPipeline.kt').read_text()
assert 'ImageInputs.fullText(s,itemId)' in analysis and 'KnowledgeRequests.context' in analysis
assert 'requestText(s,task.itemId,task)' in analysis and 'api.complete(provider,key,Prompts.automaticAnalysis()' in analysis
assert 'OutputPolicy.CONTEXT_CHARS' in analysis
assert 'Captures.finish' in vm and 'Channel<suspend () -> Unit>' in vm
assert 'vm::selectImportCollection' in ui and 'selectImportCollection(collection: ItemCollection) = captureAction' in vm
assert 'application.scope.launch' in vm
assert '"crop" -> page = "capture"' in ui and '"capture" -> finish()' in ui
for name in ['MainActivity.kt', 'StudyViewModel.kt', 'ui/StudyApp.kt', 'ui/CaptureScreen.kt', 'ui/CropScreen.kt']:
    text = (app / name).read_text()
    assert 'onPause' not in text and 'onStop' not in text and 'onDispose' not in text
assert 'Captures.reserve' in repo and 'Captures.copied' in repo and 'Captures.confirmImage' in repo
assert 'referencedMedia()' in repo and 'MIGRATION_2_3' in repo
assert 'Captures.fromBackup' in repo
print('PASS: static capture business events, app-owned ordered saves, centralized draft gate and shared crop upload path (not Android lifecycle verification)')
