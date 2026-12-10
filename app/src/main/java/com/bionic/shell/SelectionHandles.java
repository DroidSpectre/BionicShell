package com.bionic.shell;

public final class SelectionHandles {
    public static final int HANDLE_NONE = -1;
    public static final int HANDLE_START = 1;
    public static final int HANDLE_END = 2;

    private int mStartLine;
    private int mStartCol;
    private int mEndLine;
    private int mEndCol;
    private int mActiveHandle = HANDLE_NONE;

    public void set(int startLine, int startCol, int endLine, int endCol) {
        mStartLine = startLine;
        mStartCol = startCol;
        mEndLine = endLine;
        mEndCol = endCol;
        mActiveHandle = HANDLE_NONE;
    }

    public void clear() {
        mStartLine = 0;
        mStartCol = 0;
        mEndLine = 0;
        mEndCol = 0;
        mActiveHandle = HANDLE_NONE;
    }

    public boolean isEmpty() {
        return mStartLine == mEndLine && mStartCol == mEndCol;
    }

    public int getStartLine() {
        return mStartLine;
    }

    public int getStartCol() {
        return mStartCol;
    }

    public int getEndLine() {
        return mEndLine;
    }

    public int getEndCol() {
        return mEndCol;
    }

    public int getActiveHandle() {
        return mActiveHandle;
    }

    public boolean isDragging() {
        return mActiveHandle != HANDLE_NONE;
    }

    public int hitTest(float touchX, float touchY, float startX, float startY,
            float endX, float endY, float radius) {
        float startDistance = distanceSquared(touchX, touchY, startX, startY);
        float endDistance = distanceSquared(touchX, touchY, endX, endY);
        float limit = radius * radius;
        boolean startHit = startDistance <= limit;
        boolean endHit = endDistance <= limit;
        if (startHit && endHit) {
            return startDistance <= endDistance ? HANDLE_START : HANDLE_END;
        }
        if (startHit) {
            return HANDLE_START;
        }
        if (endHit) {
            return HANDLE_END;
        }
        return HANDLE_NONE;
    }

    public boolean beginDrag(int handle) {
        if (handle != HANDLE_START && handle != HANDLE_END) {
            return false;
        }
        mActiveHandle = handle;
        return true;
    }

    public void endDrag() {
        mActiveHandle = HANDLE_NONE;
    }

    public boolean dragTo(int line, int col) {
        if (mActiveHandle == HANDLE_START) {
            if (mStartLine == line && mStartCol == col) {
                return false;
            }
            mStartLine = line;
            mStartCol = col;
            return true;
        }
        if (mActiveHandle == HANDLE_END) {
            if (mEndLine == line && mEndCol == col) {
                return false;
            }
            mEndLine = line;
            mEndCol = col;
            return true;
        }
        return false;
    }

    private static float distanceSquared(float x1, float y1, float x2, float y2) {
        float dx = x1 - x2;
        float dy = y1 - y2;
        return dx * dx + dy * dy;
    }
}
