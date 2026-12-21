package com.pico.mydouyin.spatial

import com.pico.mydouyin.spatial.ui.*
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class CinemaLayoutTest {
    @Test fun mirroredWithMatchingVisualHeightAndClearance() {
        val ratio=960f/1580
        for(aspect in listOf(16f/9,9f/16,1f,2.39f,0.4f)) {
            val x=min(1f,aspect)
            val y=min(1f,1/aspect)
            for(zoom in 40..160 step 5) {
                val right=cinemaWing(x,y,zoom,0,1,ratio)
                val left=cinemaWing(x,y,zoom,0,-1,ratio)
                assertEquals(-right.x,left.x,.0001f)
                assertEquals(right.z,left.z,.0001f)
                assertEquals(2*cinemaHalfSize(zoom)*y/cinemaDistance,right.width/ratio/right.radius,.0001f)
                val inner=right.angle-atan(right.width/2/right.radius)
                assertEquals(PI.toFloat()/60,inner-atan(cinemaHalfSize(zoom)*x/cinemaDistance),.0001f)
                assertTrue(-right.z+right.width/2*sin(right.angle)<cinemaDistance)
                assertEquals(right.angle+PI.toFloat()/6,cinemaWing(x,y,zoom,30,1,ratio).angle,.0001f)
            }
        }
    }

    @Test fun stickLayoutAndLimits() {
        val p=CinemaPlacement()
        assertEquals(p,p.stick(.1f,-.23f,.01f,.2f))
        assertEquals(7.5f,p.distance,.001f)
        assertEquals(.6f,p.halfAngleTangent,.001f)
        val moved=p.stick(1f,-1f,.1f,1f)
        assertTrue(moved.yaw>0 && moved.pitch<0 && moved.distance>p.distance)
        assertTrue(moved.halfAngleTangent<p.halfAngleTangent)
        assertTrue(p.stick(0f,0f,1f,0f).zoom>p.zoom)
        assertEquals(CinemaPlacement(120,50,90,-60),CinemaPlacement(200,20,180,-90).bounded())
    }
    @Test fun wingFollowsDistance() {
        for(distance in listOf(4f,7.5f,12f)) for(zoom in listOf(50,100,160)) {
            val ratio=960f/1580
            val wing=cinemaWing(1f,.5625f,zoom,0,1,ratio,distance)
            val main=atan(cinemaHalfSize(zoom)/distance)
            assertEquals(PI.toFloat()/60,wing.angle-atan(wing.width/2/wing.radius)-main,.0001f)
        }
    }
    @Test fun rigRotation() {
        val (x,y,z,w)=CinemaPlacement(yaw=30,pitch=40).rotation()
        assertEquals(1f,x*x+y*y+z*z+w*w,.0001f)
        assertEquals(sin(Math.toRadians(40.0)).toFloat(),2*(x*w-y*z),.0001f)
        assertEquals(.5f*cos(Math.toRadians(40.0)).toFloat(),-2*(x*z+y*w),.0001f)
    }
    @Test fun immersivePoseBoundsAndRotation() {
        val clamped=ImmersivePose(yaw=200f,pitch=90f,swayX=10f,moveZ=-10f,zoom=3f).bounded(full360=false)
        assertEquals(120f,clamped.yaw,.001f)
        assertEquals(60f,clamped.pitch,.001f)
        assertEquals(4f,clamped.swayX,.001f)
        assertEquals(-6f,clamped.moveZ,.001f)
        assertEquals(2f,clamped.zoom,.001f)
        val wrapped=ImmersivePose(yaw=200f).bounded(full360=true)
        assertEquals(-160f,wrapped.yaw,.001f)
        val (x,y,z,w)=ImmersivePose(yaw=30f,pitch=20f).rotation()
        assertEquals(1f,x*x+y*y+z*z+w*w,.0001f)
    }
}

