package com.rm.acidulous.desktop

import java.awt.AWTEvent
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.MouseEvent

/**
 * On a Mac, Ctrl-click is a right-click, as everywhere on a Mac: its events go
 * on as right-button events without the Ctrl. The shared code's onRightClick
 * then opens what a long press does, at once.
 */
internal object RightClickHold {
    /** The left button went down with Ctrl held, so its events until the next press are a right-click's. */
    private var ctrlClick = false

    fun install() {
        if (!onMac) return
        Toolkit.getDefaultToolkit().systemEventQueue.push(object : EventQueue() {
            override fun dispatchEvent(event: AWTEvent) {
                super.dispatchEvent(if (event is MouseEvent) map(event) else event)
            }
        })
    }

    private fun map(e: MouseEvent): MouseEvent {
        if (e.id == MouseEvent.MOUSE_PRESSED && e.button == MouseEvent.BUTTON1) {
            ctrlClick = e.modifiersEx and InputEvent.CTRL_DOWN_MASK != 0
        }
        if (!ctrlClick) return e
        val ownButton = e.button == MouseEvent.BUTTON1
        if (!ownButton && e.id != MouseEvent.MOUSE_DRAGGED) return e
        var mods = e.modifiersEx and InputEvent.CTRL_DOWN_MASK.inv()
        if (mods and InputEvent.BUTTON1_DOWN_MASK != 0) {
            mods = mods and InputEvent.BUTTON1_DOWN_MASK.inv() or InputEvent.BUTTON3_DOWN_MASK
        }
        return MouseEvent(
            e.component, e.id, e.`when`, mods, e.x, e.y, e.xOnScreen, e.yOnScreen,
            e.clickCount, e.id == MouseEvent.MOUSE_PRESSED || e.id == MouseEvent.MOUSE_RELEASED,
            if (ownButton) MouseEvent.BUTTON3 else e.button,
        )
    }
}
