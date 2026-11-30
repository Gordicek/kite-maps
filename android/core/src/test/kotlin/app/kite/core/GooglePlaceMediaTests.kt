package app.kite.core

import kotlinx.coroutines.runBlocking
import kotlin.test.*

class GooglePlaceMediaTests {
    @Test fun structurallyReadsNestedPanoramaAndTileLevels() {
        val node = Json.parse("""[[1],[2,"AbCdEfGhIjKlMnOpQrStUv"],[null,null,null,[[[[256,512]],[[512,1024]],[[1024,2048]]],[512,512]]],null,null,[[null,[[null,null,50.087,14.421],null,[252.5]]]]]""")
        val direct = StreetView.parse(Json.write(listOf(listOf(0), node)))
        val byId = StreetView.parse(")]}'\n" + Json.write(listOf(listOf(0), listOf(node))))
        assertEquals(direct, byId)
        val p = assertNotNull(direct)
        assertEquals(2048 to 1024, p.size(2))
        assertEquals(512, p.tileSize)
        assertEquals(252.5, p.heading)
        assertEquals(LatLng(50.087, 14.421), p.location)
    }

    @Test fun separatesGalleryPhotosFromAvatarsAndStreetView() {
        val paths = listOf("https://lh3.googleusercontent.com/gps-cs-s/photoA=w400-h400",
            "https://lh3.googleusercontent.com/gps-cs-s/photoA=w80-h80",
            "https://lh4.googleusercontent.com/p/AF1QipPhotoB=s640",
            "https://lh3.googleusercontent.com/a/Avatar",
            "https://streetviewpixels-pa.googleapis.com/v1/thumbnail?panoid=AbCdEfGhIjKlMnOpQrStUv&yaw=22")
        assertEquals(listOf("https://lh3.googleusercontent.com/gps-cs-s/photoA=w800-h600",
            "https://lh4.googleusercontent.com/p/AF1QipPhotoB=w800-h600"), GooglePlaceMedia.imageUrls(paths, 10))
        assertEquals(StreetView.Hint("AbCdEfGhIjKlMnOpQrStUv", 22.0), GooglePlaceMedia.streetViewHint(paths))
        val row = listOf("wrb.fr", "hspqX", Json.write(listOf(paths)))
        val envelope = ")]}'\n\n100\n" + Json.write(listOf(row))
        assertEquals(2, GooglePlaceMedia.photos(envelope).size)
    }

    @Test fun parsesReviewsAndUsesUnsignedGoogleFeatureIds() {
        val json = Json.parse("""[null,null,[[[null,"Dana",null],"yesterday",null,"Good coffee",5],[[null,"Alex"],"last week",null,null,4]]]""")
        val reviews = GooglePlaceMedia.reviews(json)
        assertEquals(listOf("Dana", "Alex"), reviews.map { it.author })
        assertEquals("Good coffee", reviews.first().text)
        assertNull(reviews.last().text)
        assertContains(assertNotNull(GooglePlaceMedia.reviewParameter("0x1:0xffffffffffffffff")), "!2y18446744073709551615")
        assertEquals("18446744073709551615", GooglePlaceMedia.cid("0x1:0xffffffffffffffff"))
        assertNull(GooglePlaceMedia.photoRequest("not-a-feature-id"))
    }

    @Test fun panoramaLinksKeepNearbyWalksAndExcludeHistoricalImagery() {
        val node = Json.parse("""[[1],[2,"AbCdEfGhIjKlMnOpQrStUv"],null,null,null,[[null,
          [[null,null,50.087,14.421],null,[252.5]],null,
          [[[[2,"firstWalkPanorama12345"],null,[[null,null,50.08709,14.421]]],
            [[2,"nextWalkPanorama123456"],null,[[null,null,50.0872,14.421]]],
            [[2,"olderViewPanorama12345"],null,[[null,null,50.087,14.42115]]]]],null,null,null,null,
          [[2,[2020,1]]]]]]""")
        val p = assertNotNull(StreetView.parse(Json.write(listOf(listOf(0), node))))
        val link = p.links.single()
        assertEquals("firstWalkPanorama12345", link.id)
        assertEquals(0.0, link.bearing, 0.001)
    }


    @Test fun publicPageAttachesOnlyContributorPhotosToTheirReview() {
        val rows = """[{"author":"Dana","rating":5,"text":"Good coffee","photos":[
            "https://lh3.googleusercontent.com/a/Avatar",
            "https://lh3.googleusercontent.com/grass-cs/CustomerPhoto=k-no"
        ]},{"author":"Alex","rating":4,"photos":[]}]"""
        val (first, second) = GooglePlaceMedia.publicPageReviews(rows)
        assertEquals(listOf("https://lh3.googleusercontent.com/grass-cs/CustomerPhoto=w800-h600"), first.photos)
        assertTrue(second.photos.isEmpty())
    }


    @Test fun publicPageReadsTheRatingDistributionAndContributorMetadata() {
        val page = GooglePlaceMedia.publicReviewDetails("""{
            "histogram":[1,2,7,23,180],
            "reviews":[{"id":"a","author":"Dana","rating":5,"likes":12,
                "avatar":"https://lh3.googleusercontent.com/a/Avatar"},
                {"author":"Ignored host","rating":4,"likes":-2,"avatar":"https://example.com/a/Other"}]
        }""")
        assertEquals(listOf(1, 2, 7, 23, 180), page.histogram)
        assertEquals("a", page.reviews.first().id)
        assertEquals(12, page.reviews.first().likes)
        assertEquals("https://lh3.googleusercontent.com/a/Avatar", page.reviews.first().avatar)
        assertNull(page.reviews.last().avatar)
        assertNull(page.reviews.last().likes)
    }

    @Test fun popularTimesIgnoreInvalidHoursAndDeduplicateTheProviderRows() {
        val days = GooglePlaceMedia.popularTimes(Json.parse("""[[[7,[[15,92],[24,80],[16,57],[15,11]]],[0,[[9,20]]],[1,[[8,5],[9,125]]]]]"""))
        assertEquals(listOf(BusyDay(1, listOf(BusyHour(8, 5))), BusyDay(7, listOf(BusyHour(15, 92), BusyHour(16, 57)))), days)
    }

    @Test fun publicListingUsesTheSelectedPlaceEvenWhenItContainsOtherCharts() {
        fun place(id: String, busy: Int) = MutableList<Any?>(85) { null }.apply {
            this[10] = id
            this[84] = listOf(listOf(listOf(2, listOf(listOf(15, busy)))))
        }
        val payload = ")]}'\n" + Json.write(listOf(place("0x1:0x1", 43), place("0x1:0x2", 78)))
        val body = Json.write(listOf(null, payload))
        assertEquals(listOf(BusyDay(2, listOf(BusyHour(15, 78)))), GooglePlaceMedia.listingPopularTimes(body, "0x1:0x2"))
        assertTrue(GooglePlaceMedia.listingPopularTimes(body, "0x1:0x3").isEmpty())
    }

    @Test fun popularTimesRepeatTheSameLookupOnceAfterAnEmptyReply() = runBlocking {
        val chart = listOf(BusyDay(2, listOf(BusyHour(15, 80))))
        val calls = mutableListOf<String>()
        val result = resolvePopularTimes(true, {
            calls += if (it) "retry" else "lookup"
            if (it) chart else emptyList()
        }) { calls += "wait" }
        assertEquals(chart, result)
        assertEquals(listOf("lookup", "wait", "retry"), calls)
    }

    @Test fun focusedPopularTimesRequireTheSelectedPlacesId() {
        val focused = MutableList<Any?>(85) { null }
        focused[10] = "0x1:0x2"
        focused[84] = listOf(listOf(listOf(2L, listOf(listOf(15L, 80L)))))
        val result = MutableList<Any?>(15) { null }.apply { this[14] = focused }
        val root = listOf(listOf(null, listOf(result)))
        assertEquals(listOf(BusyDay(2, listOf(BusyHour(15, 80)))), SearchParser.popularTimesFor(root, "0x1:0x2"))
        assertNull(SearchParser.popularTimesFor(root, "0x1:0x3"))
    }

    @Test fun legacyReviewPagingAdvancesByTheNumberOfProviderRows() {
        val answer = Json.parse("""[null,null,[[[null,"Dana"],"yesterday",null,"Good coffee",5],[null]]]""")
        val page = GooglePlaceMedia.legacyReviewPage(answer, 20)
        assertEquals(listOf("Dana"), page.reviews.map { it.author })
        assertEquals("legacy:22", page.nextToken)
        assertNull(GooglePlaceMedia.legacyReviewPage(Json.parse("[null,null,[]]"), 22).nextToken)
        assertContains(assertNotNull(GoogleReviews.url("0x1:0x2", offset = 22)), "!1i22!2i20")
    }

    @Test fun popularTimesSkipTheWaitWhenDisabledOrAlreadyFound() = runBlocking {
        val chart = listOf(BusyDay(2, listOf(BusyHour(15, 80))))
        assertEquals(chart, resolvePopularTimes(true, { chart }) { fail("Already found a chart") })
        assertEquals(emptyList(), resolvePopularTimes(false, { emptyList() }) { fail("The retry is disabled") })
    }

}
