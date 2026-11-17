#!/usr/bin/env python3
"""Static lifecycle contract checks, not Android runtime/device tests."""
from pathlib import Path
import xml.etree.ElementTree as ET
root = Path(__file__).resolve().parent.parent
src = root / 'app/src/main/java/cn/shishu/study'
vm = (src / 'StudyViewModel.kt').read_text()
app = (src / 'MainActivity.kt').read_text()
controller = (src / 'AiController.kt').read_text()
worker = (src / 'background/StudyWorker.kt').read_text()
scheduler = (src / 'background/TaskScheduler.kt').read_text()
notifications = (src / 'background/TaskNotifications.kt').read_text()
assert 'val ai = application.ai' in vm and 'AiController(repo,' not in vm
assert 'CoroutineScope(kotlinx.coroutines.SupervisorJob()' in app
assert 'TaskQueue.enqueue' in controller and 'scope.launch' in controller
assert 'onCleared' not in vm and 'onDestroy' not in app
assert 'CoroutineWorker' in worker and 'setForeground(' in worker
assert 'withTimeout(330_000)' not in worker and 'RequestPolicy.stageMillis' in worker
assert 'RequestPolicy.stageMillis(execution, task)' in worker and 'request(app, execution, task, lease)' in worker
assert 'serial.tryLock()' in worker and 'serial.withLock' not in worker
assert 'Only the head is scheduled' in scheduler
assert 'TaskResults.saveStage' in worker and 'TaskQueue.partial' in worker
assert 'ExistingWorkPolicy.KEEP' in scheduler and 'NetworkType.CONNECTED' in scheduler
assert 'BackoffPolicy.EXPONENTIAL' in scheduler and 'serial = Mutex()' in scheduler
assert 'scheduler.stop(id)' in scheduler and 'goAsync()' in scheduler
assert 'CancelTaskReceiver.ACTION' in notifications and 'PendingIntent.FLAG_IMMUTABLE' in notifications
manifest = ET.parse(root / 'app/src/main/AndroidManifest.xml').getroot()
a = '{http://schemas.android.com/apk/res/android}'
permissions = {e.attrib[a+'name'] for e in manifest.findall('uses-permission')}
assert {'android.permission.POST_NOTIFICATIONS','android.permission.FOREGROUND_SERVICE','android.permission.FOREGROUND_SERVICE_DATA_SYNC'} <= permissions
assert any(e.attrib.get(a+'foregroundServiceType') == 'dataSync' for e in manifest.findall('application/service'))
assert any(e.attrib.get(a+'name') == '.background.CancelTaskReceiver' and e.attrib.get(a+'exported') == 'false' for e in manifest.findall('application/receiver'))
print('PASS: static application ownership, durable dispatch, foreground type and explicit notification cancellation contracts (not runtime verification)')
