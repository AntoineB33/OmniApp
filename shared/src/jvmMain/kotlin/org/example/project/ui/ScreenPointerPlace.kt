package org.example.project.ui

import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Robot

/** Desktop: the mouse pointer on the screen, put back where it was by the platform's own pointer ([Robot]). */
object ScreenPointerPlace : PointerPlace {
    private val robot by lazy { runCatching { if (GraphicsEnvironment.isHeadless()) null else Robot() }.getOrNull() }

    override fun here(): Any? = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()

    override fun goTo(place: Any): Boolean {
        val at = place as? Point ?: return false
        val mover = robot ?: return false
        mover.mouseMove(at.x, at.y)
        return true
    }
}
