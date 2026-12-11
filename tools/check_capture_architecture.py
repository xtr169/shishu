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
assert 'requestText(s,task.itemId,task)' in analysis and 'api.complete(provider,key,Prompts.automaticAnalysis(methodScope.isNotEmpty())' in analysis
assert 'val methodScope = MethodObservationInput.scope(s, task)' in analysis and 'MethodObservationInput.checkpoint' in (core/'TaskResults.kt').read_text()
assert 'OutputPolicy.CONTEXT_CHARS' in analysis
assert 'Captures.finish' in vm and 'Channel<suspend () -> Unit>' in vm
assert 'vm::selectImportCollection' in (app/'ui/SettingsScreen.kt').read_text() and 'selectImportCollection(collection: ItemCollection) = captureAction' in vm
assert 'application.scope.launch' in vm
assert 'nav.endCapture(null,false)' in ui and 'vm.leaveCapture' in ui and 'vm.finishCapture' in ui
assert 'Place.CROP ->' in ui and 'nav.imported(ticket.token' in ui and 'Captures.reserveImport' in repo
assert 'StudyNavState' in ui and 'ModalNavigationDrawer' in ui and 'NavigationBarItem(' not in ui
assert 'nav.library' in ui and 'nav.anchor(' in ui and 'location.search(now())' in (app/'ui/LibraryScreens.kt').read_text()
assert 'localTaskId' in (app/'MainActivity.kt').read_text() and 'localTaskId' in (app/'background/TaskNotifications.kt').read_text()
assert 'repo.authorizeDispatch' in worker and 'TaskQueue.markDispatch' in repo
assert 'beforeSend()' in analysis and 'retryOnConnectionFailure(false)' in (core/'ProviderApi.kt').read_text()
for name in ['MainActivity.kt', 'StudyViewModel.kt', 'ui/StudyApp.kt', 'ui/CaptureScreen.kt', 'ui/CropScreen.kt']:
    text = (app / name).read_text()
    assert 'onPause' not in text and 'onStop' not in text and 'onDispose' not in text
assert 'Captures.reserve' in repo and 'Captures.copied' in repo and 'Captures.confirmImage' in repo
assert 'referencedMedia()' in repo and 'MIGRATION_2_3' in repo
assert 'Captures.fromBackup' in repo
result = (app/'ui/IntakeScreens.kt').read_text()
details = (app/'ui/LibraryScreens.kt').read_text()
revision = (app/'ui/IntakeRevisionScreen.kt').read_text()
assert 'nav=nav.endCapture(id,' in ui and 'IntakeSummary(s,item,edit,open)' in details
assert 'view.revisionAnchor' in result and 'go(Place.REVISION,anchor)' in result and 'ReceiptLinks(receipt,s,open)' in result
assert 'Place.REVISION -> IntakeRevisionScreen' in ui and 'IntakeRevisions.forItem(snapshot, itemId)' in revision
assert 'IntakeRevisions.writable(snapshot, receipt, dialogue)' in revision and 'writable(snapshot, receipt, dialogue)' in (core/'IntakeRevisions.kt').read_text()
assert 'IntakeCorrection(receipt.id, revision, anchor, change, operation)' in revision and 'vm.repo.correctIntake(request)' in revision
assert 'suspend fun correctIntake(request: IntakeCorrection)' in repo and 'request.submit({ mutable.value }, ::commit)' in repo
assert all(name not in details + result + revision for name in ['reuseSaved(', 'readStudentWork(', 'readTranscriptPreview(', 'IntakeAnalysis.apply('])
assert 'expectedGeneration = before.generation, expectedStage = before.stage' in worker
print('PASS: static capture business events, app-owned ordered saves, centralized draft gate and shared crop upload path (not Android lifecycle verification)')
