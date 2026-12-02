package io.github.ezn24.droidcar.nav

import io.github.ezn24.droidcar.iap2.RouteGuidanceUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AmapAutoSourceTest {
    @Test
    fun documentedIconsMapToManeuvers() {
        assertEquals(RouteGuidanceUpdate.TYPE_LEFT, AmapAutoSource.maneuverOf(2)?.first)
        assertEquals(RouteGuidanceUpdate.TYPE_RIGHT, AmapAutoSource.maneuverOf(3)?.first)
        assertEquals(RouteGuidanceUpdate.TYPE_SLIGHT_RIGHT, AmapAutoSource.maneuverOf(5)?.first)
        assertEquals(RouteGuidanceUpdate.JUNCTION_ROUNDABOUT, AmapAutoSource.maneuverOf(11)?.second)
    }

    @Test
    fun unknownIconsAreNotGuessed() {
        assertNull(AmapAutoSource.maneuverOf(66))
        assertNull(AmapAutoSource.maneuverOf(null))
    }

    @Test
    fun distanceTextIsNumberOnly() {
        assertEquals("580", AmapAutoSource.distanceOf(580).text)
        assertEquals(RouteGuidanceUpdate.UNIT_METERS, AmapAutoSource.distanceOf(580).unit)
        assertEquals("1.6", AmapAutoSource.distanceOf(1642).text)
        assertEquals(RouteGuidanceUpdate.UNIT_KM, AmapAutoSource.distanceOf(1642).unit)
    }

    private fun row(vararg codes: Int) =
        """{"drive_way_enabled":true,"drive_way_size":${codes.size},"drive_way_info":[""" +
            codes.withIndex().joinToString(",") { (i, c) ->
                """{"drive_way_number":$i,"drive_way_lane_Back_icon":"$c","drive_way_lane_Extended":"0","trafficLaneAdvised":false}"""
            } + "]}"

    @Test
    fun capturedRowStraightLanesThenDarkRight() {
        // Screen 2026-11-29: three white straights, one dark right turn
        val cells = AmapAutoSource.parseLanes(row(15, 15, 15, 3))
        val lanes = AmapAutoSource.lanesOf(cells, RouteGuidanceUpdate.TYPE_STRAIGHT)
        assertEquals(
            listOf(
                RouteGuidanceUpdate.Lane(listOf(0), 0),
                RouteGuidanceUpdate.Lane(listOf(0), 0),
                RouteGuidanceUpdate.Lane(listOf(0), 0),
                RouteGuidanceUpdate.Lane(listOf(90), null),
            ),
            lanes,
        )
    }

    @Test
    fun capturedRowDarkStraightsWhiteRight() {
        val lanes = AmapAutoSource.lanesOf(AmapAutoSource.parseLanes(row(0, 0, 0, 18)), RouteGuidanceUpdate.TYPE_RIGHT)
        assertEquals(RouteGuidanceUpdate.Lane(listOf(0), null), lanes[0])
        assertEquals(RouteGuidanceUpdate.Lane(listOf(90), 90), lanes[3])
    }

    @Test
    fun capturedLeftPlusStraightWithStraightWhite() {
        // Screen 2026-11-29: first lane left (dark) + straight (white), four white straights, dark right
        val lanes = AmapAutoSource.lanesOf(AmapAutoSource.parseLanes(row(30, 15, 15, 15, 15, 3)), null)
        assertEquals(RouteGuidanceUpdate.Lane(listOf(0, -90), 0), lanes[0])
        assertEquals(6, lanes.size)
    }

    @Test
    fun capturedMixedRows() {
        // Screens 2026-11-29 (second drive)
        val a = AmapAutoSource.lanesOf(AmapAutoSource.parseLanes(row(1, 1, 15, 15, 32, 3)), null)
        assertEquals(RouteGuidanceUpdate.Lane(listOf(-90), null), a[0])
        assertEquals(RouteGuidanceUpdate.Lane(listOf(0, 90), 0), a[4])
        val b = AmapAutoSource.lanesOf(AmapAutoSource.parseLanes(row(44, 0, 0, 0, 3)), null)
        assertEquals(RouteGuidanceUpdate.Lane(listOf(-90, -180), -180), b[0])
        val c = AmapAutoSource.lanesOf(AmapAutoSource.parseLanes(row(31, 0)), null)
        assertEquals(RouteGuidanceUpdate.Lane(listOf(0, -90), -90), c[0])
        val d = AmapAutoSource.lanesOf(AmapAutoSource.parseLanes(row(15, 15, 54)), null)
        assertEquals(RouteGuidanceUpdate.Lane(listOf(0), null), d[2])
    }

    @Test
    fun tableCoversUnseenTurns() {
        // From Amap's own lane table: 16 = white left, 33 = straight + right with right white, 75 = right + U-turn left with U-turn white
        val lanes = AmapAutoSource.lanesOf(AmapAutoSource.parseLanes(row(16, 33, 75)), null)
        assertEquals(RouteGuidanceUpdate.Lane(listOf(-90), -90), lanes[0])
        assertEquals(RouteGuidanceUpdate.Lane(listOf(0, 90), 90), lanes[1])
        assertEquals(RouteGuidanceUpdate.Lane(listOf(90, -180), -180), lanes[2])
    }

    @Test
    fun specialLaneWithholdsTheRow() {
        assertEquals(emptyList<RouteGuidanceUpdate.Lane>(), AmapAutoSource.lanesOf(AmapAutoSource.parseLanes(row(0, 13)), null))
    }

    @Test
    fun unknownCodeWithholdsTheRow() {
        assertEquals(emptyList<RouteGuidanceUpdate.Lane>(), AmapAutoSource.lanesOf(AmapAutoSource.parseLanes(row(0, 99)), null))
    }

    @Test
    fun disabledRowIsEmpty() {
        assertEquals(
            emptyList<AmapAutoSource.LaneCell>(),
            AmapAutoSource.parseLanes("""{"drive_way_enabled":false,"drive_way_size":0,"drive_way_info":[]}"""),
        )
    }
}
