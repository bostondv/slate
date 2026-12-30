package com.slate.tv.ui.touch

import com.slate.tv.domain.NavDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormFactorTest {

    @Test
    fun aTelevisionIsATelevisionWhateverItsSize() {
        assertEquals(FormFactor.TV, formFactorFor(isTelevision = true, widthDp = 960, heightDp = 540))
        assertEquals(FormFactor.TV, formFactorFor(isTelevision = true, widthDp = 360, heightDp = 640))
    }

    @Test
    fun aPhoneStaysAPhoneOnItsSide() {
        assertEquals(FormFactor.PHONE, formFactorFor(false, widthDp = 412, heightDp = 915))
        assertEquals(FormFactor.PHONE, formFactorFor(false, widthDp = 915, heightDp = 412))
    }

    @Test
    fun aTabletIsATabletInBothOrientationsAndAPhoneWhenNarrow() {
        assertEquals(FormFactor.TABLET, formFactorFor(false, widthDp = 1280, heightDp = 800))
        assertEquals(FormFactor.TABLET, formFactorFor(false, widthDp = 800, heightDp = 1280))
        assertEquals(FormFactor.TABLET, formFactorFor(false, widthDp = 600, heightDp = 480))
        assertEquals(FormFactor.PHONE, formFactorFor(false, widthDp = 599, heightDp = 800))
        assertEquals(FormFactor.PHONE, formFactorFor(false, widthDp = 640, heightDp = 479))
    }

    @Test
    fun backGoesToWhereSearchAndSettingsWereOpenedThenHomeThenOut() {
        assertEquals(NavDestination.MOVIES, touchBackTarget(NavDestination.SEARCH, origin = NavDestination.MOVIES))
        assertEquals(NavDestination.LIBRARY, touchBackTarget(NavDestination.SETTINGS, origin = NavDestination.LIBRARY))
        assertEquals(NavDestination.HOME, touchBackTarget(NavDestination.SERIES, origin = NavDestination.SERIES))
        assertNull(touchBackTarget(NavDestination.HOME, origin = NavDestination.HOME))
    }
}
