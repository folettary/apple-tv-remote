package app.tvremote.core

import app.tvremote.core.shuffle.Christmas
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChristmasTest {
    private fun isIt(show: String, title: String, summary: String?, aired: String?) = Christmas.isIt(show, title, summary, aired?.let(LocalDate::parse))

    @Test fun byItsTitleWheneverItAired() {
        assertTrue(isIt("Futurama", "I Know What You Did Next Xmas", null, "2023-08-28"))
        assertTrue(isIt("The Simpsons", "The Nightmare After Krustmas", null, null))
        assertTrue(isIt("The Simpsons", "'Tis the 30th Season", null, "2018-12-09"))
    }

    @Test fun byItsStoryAroundThen() {
        assertTrue(isIt("Bob's Burgers", "Nice-Capades", "When a grumpy mall Santa threatens the kids with the dreaded Naughty List", "2015-11-15"))
        assertTrue(isIt("The Simpsons", "Holidays of Future Passed", "Bart, Lisa and their children spend the holidays at Marge and Homer's house.", "2011-12-11"))
        assertTrue(isIt("American Dad!", "Gifted Me Liberty", "Stan finds out who didn't bring a gift to the CIA's Secret Santa party", "2016-06-13"))
    }

    @Test fun byNameWhenNothingSaysSo() {
        assertTrue(isIt("Bob's Burgers", "The Bleakening (2)", "Linda is determined to host a party", "2017-12-10"))
        assertTrue(isIt("The Simpsons", "The Way of the Dog", "A dog trainer comes to town", "2020-05-17"))
        assertFalse(isIt("Another Show", "Gone Boy", null, "2017-12-10"))
    }

    @Test fun notEveryDecemberEpisodeOrEverySanta() {
        assertFalse(isIt("The Simpsons", "Homer's Triple Bypass", "Homer sees a discount doctor.", "1992-12-17"))
        assertFalse(isIt("The Simpsons", "Dog of Death", "Santa's Little Helper gets sick.", "1992-12-12"))
        assertFalse(isIt("The Simpsons", "The Bonfire of the Manatees", "The family returns from a trip to \"Santa's Village\".", "2005-09-11"))
        assertFalse(isIt("South Park", "The Problem with a Poo", "He may be fired as the Director of the Annual Christmas Pageant.", "2018-10-10"))
        assertFalse(isIt("American Dad!", "Kung Pao Turkey", "Plans for a perfect Thanksgiving; her parents join them for the holiday.", "2013-11-24"))
        assertFalse(isIt("The Simpsons", "Fat Man and Little Boy", "Bart meets a gag-gift entrepreneur.", "2004-12-12"))
        assertFalse(isIt("Bones", "Santa Fe", "A holiday in the sun, away from it all.", "2010-06-01"))
    }
}
