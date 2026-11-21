package cn.shishu.core

import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class StudyNavTest {
    @Test fun savedLibraryFilterAndScrollReturnWithOriginNotWithChildOrOldCallback() {
        val filter=SearchFilter(query="原题",knowledge="函数",collection=ItemCollection.WRONG,state=LearningState.STUCK)
        val library=StudyNavState().select(Place.LIBRARY).search(filter,7).anchor(filter,7,23,16)
        val child=library.push(Place.ITEM,"page").push(Place.RECEIPT,"receipt").push(Place.ITEM,"six")
        assertEquals(child,child.anchor(filter,7,0,0));val restored=codec.decodeFromString<StudyNavState>(codec.encodeToString(child))
        assertEquals(library,restored.back().back().back());assertEquals(filter.copy(since=3*86_400_000L),restored.library.search(10*86_400_000L))
        assertEquals(library,library.select(Place.HOME).select(Place.LIBRARY));val changed=library.search(SearchFilter(query="第7题"),0)
        assertEquals(changed,changed.anchor(filter,7,1,3));assertEquals(0,changed.library.first)
    }
    @Test fun drawerBackAndRootSwitchNeverStackRoots() {
        val library=StudyNavState().menu(true).select(Place.LIBRARY)
        assertEquals(library,library.menu(true).back());assertTrue(library.select(Place.KNOWLEDGE).stack.isEmpty());assertEquals(Place.HOME,library.back().root)
        val receipt=library.push(Place.ITEM,"source").push(Place.RECEIPT,"receipt");val child=receipt.push(Place.ITEM,"six")
        assertEquals(child,child.push(Place.NODE,"node").back());assertEquals(receipt,child.back());assertEquals(library,receipt.back().back())
        assertEquals(child,codec.decodeFromString<StudyNavState>(codec.encodeToString(child)))
        assertEquals(Place.SETTINGS,library.select(Place.SETTINGS).push(Place.PROGRESS).back().current.place)
    }
    @Test fun importAndNoticeHaveIndependentStableTargetsAcrossRecreation() {
        val original=Item(title="原页");val draft=Captures.begin(Snapshot(),original);val ticket=ImportTicket(newId(),draft.captures.single().id,original.id,true,false)
        val ingest=StudyNavState().launch(ticket);val reserved=Captures.reserveImport(draft,ticket,listOf("content://synthetic/one"))
        assertEquals(reserved,Captures.reserveImport(reserved,ticket,listOf("content://synthetic/one")))
        assertThrows(IllegalArgumentException::class.java){Captures.reserveImport(draft,ticket.copy(session=newId()),listOf("content://synthetic/one"))}
        val target=newId();val crop=ingest.imported(ticket.token,"crop",false).notifyTask(target).notifyTask(target);assertEquals(crop,crop.imported(ticket.token,"other",false))
        assertEquals(crop,crop.select(Place.SETTINGS));assertEquals(crop,crop.menu(true));assertEquals(crop,crop.openNotice(Snapshot()))
        val restored=codec.decodeFromString<StudyNavState>(codec.encodeToString(crop));val editor=restored.back();assertEquals(Place.CAPTURE,editor.current.place)
        val left=editor.endCapture(original.id,true);assertTrue(left.deferred);assertEquals(listOf(target),left.notices);val removed=left.openNotice(Snapshot());assertEquals(Place.REMOVED,removed.current.place);assertEquals(left.current,removed.back().current);assertTrue(removed.notices.isEmpty())
        assertEquals(Place.HOME,ingest.imported(ticket.token,null,true).current.place)
    }
    @Test fun cancellingBlankCaptureOrLeavingChangedDraftNeverFinishesIt() {
        val blank=Item();val empty=Captures.begin(Snapshot(),blank);assertTrue(Captures.leave(empty,blank.id).items.isEmpty())
        val withText=empty.saveItem(blank.copy(text="留作草稿"));val left=TaskQueue.reconcile(withText,Captures.leave(withText,blank.id))
        assertTrue(Captures.blocked(left,blank.id));assertTrue(left.receipts.isEmpty() && left.tasks.isEmpty())
        val initial=completeIntake(Snapshot(),Item(text="既有笔记"));val editor=Captures.begin(initial,initial.items.single())
        val unchanged=TaskQueue.reconcile(editor,Captures.leave(editor,editor.items.single().id));assertEquals(initial.receipts,unchanged.receipts);assertFalse(Captures.blocked(unchanged,unchanged.items.single().id))
    }
}
