package com.bionic.shell;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class SelectionHandlesTest {

    @Test
    public void hitTestFindsNearestHandle() {
        SelectionHandles handles = new SelectionHandles();
        handles.set(1, 2, 4, 5);
        assertEquals(SelectionHandles.HANDLE_START,
                handles.hitTest(10.0f, 20.0f, 10.0f, 20.0f, 100.0f, 200.0f, 12.0f));
        assertEquals(SelectionHandles.HANDLE_END,
                handles.hitTest(98.0f, 198.0f, 10.0f, 20.0f, 100.0f, 200.0f, 12.0f));
        assertEquals(SelectionHandles.HANDLE_NONE,
                handles.hitTest(50.0f, 50.0f, 10.0f, 20.0f, 100.0f, 200.0f, 12.0f));
    }

    @Test
    public void overlappingHandlesPickCloserHandle() {
        SelectionHandles handles = new SelectionHandles();
        assertEquals(SelectionHandles.HANDLE_END,
                handles.hitTest(6.0f, 0.0f, 0.0f, 0.0f, 10.0f, 0.0f, 20.0f));
    }

    @Test
    public void dragUpdatesOnlyActiveHandle() {
        SelectionHandles handles = new SelectionHandles();
        handles.set(1, 1, 3, 3);
        assertTrue(handles.beginDrag(SelectionHandles.HANDLE_START));
        assertTrue(handles.dragTo(0, 4));
        assertEquals(0, handles.getStartLine());
        assertEquals(4, handles.getStartCol());
        assertEquals(3, handles.getEndLine());
        assertEquals(3, handles.getEndCol());
    }

    @Test
    public void dragWithoutActiveHandleDoesNothing() {
        SelectionHandles handles = new SelectionHandles();
        handles.set(1, 1, 3, 3);
        assertFalse(handles.dragTo(2, 2));
        assertFalse(handles.isDragging());
    }

    @Test
    public void dragToSameCellReportsNoChange() {
        SelectionHandles handles = new SelectionHandles();
        handles.set(1, 1, 3, 3);
        handles.beginDrag(SelectionHandles.HANDLE_END);
        assertFalse(handles.dragTo(3, 3));
        assertTrue(handles.dragTo(4, 0));
    }

    @Test
    public void endDragClearsActiveHandle() {
        SelectionHandles handles = new SelectionHandles();
        handles.set(1, 1, 3, 3);
        handles.beginDrag(SelectionHandles.HANDLE_END);
        assertTrue(handles.isDragging());
        handles.endDrag();
        assertFalse(handles.isDragging());
    }

    @Test
    public void clearResetsHandlesAndDrag() {
        SelectionHandles handles = new SelectionHandles();
        handles.set(1, 1, 3, 3);
        handles.beginDrag(SelectionHandles.HANDLE_START);
        handles.clear();
        assertTrue(handles.isEmpty());
        assertFalse(handles.isDragging());
        assertEquals(SelectionHandles.HANDLE_NONE, handles.getActiveHandle());
    }
}
