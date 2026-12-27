package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeroBackdropStateTest {
    @After fun clear() { HeroBackdropState.update(null); HeroBackdropState.lastDisplayedUrl = null }

    @Test fun delayedDisplayedHeroCannotSeedANewlyClickedTitle() {
        HeroBackdropState.update("previous-hero")
        assertNull(HeroBackdropState.consumeForTitle("obsession", "movie"))
        HeroBackdropState.updateForTitle("obsession", "movie", "obsession-art")
        assertEquals("obsession-art", HeroBackdropState.consumeForTitle("obsession", "movie"))
        assertNull(HeroBackdropState.consumeForTitle("obsession", "movie"))
    }

    @Test fun navigationRequiresBothTitleAndTypeAndClearsMismatches() {
        HeroBackdropState.updateForTitle("123", "movie", "movie-art")
        assertNull(HeroBackdropState.consumeForTitle("123", "series"))
        assertNull(HeroBackdropState.consumeForTitle("123", "movie"))
        HeroBackdropState.updateForTitle("123", "movie", "movie-art")
        assertNull(HeroBackdropState.consumeForTitle("456", "movie"))
    }

    private fun card(episode: Int = 2, backdrop: String? = "card-art") = ContinueWatchingItem.NextUp(
        NextUpInfo(
            contentId = "tt1", contentType = "series", name = "Show", poster = null, backdrop = backdrop, logo = "logo",
            videoId = "", season = 1, episode = episode, episodeTitle = null, thumbnail = null, hasAired = true, lastWatched = 0L, sortTimestamp = 0L
        )
    )

    @Test fun aCardOpensItsTitleWithThePictureHomeShowsForIt() {
        HeroBackdropState.selectPageArtwork(card().heroOwnerKey(), "home-art")
        HeroBackdropState.updateForCard(card())
        assertEquals(TitleHeroArtwork("home-art", "logo"), HeroBackdropState.consumeArtworkForTitle("tt1", "series"))
    }

    @Test fun aComingUpCardOpensItsTitleWithThePictureHomeShowsForIt() {
        HeroBackdropState.selectPageArtwork(card().heroOwnerKey(), "home-art")
        var handedOver: TitleHeroArtwork? = null
        comingUpOpener { id, type, _ -> handedOver = HeroBackdropState.consumeArtworkForTitle(id, type) }(card())
        assertEquals(TitleHeroArtwork("home-art", "logo"), handedOver)
    }

    private fun poster(
        id: String = "tt1", background: String? = "own-art", landscape: String? = null, type: String = "movie"
    ) = MetaPreview(
        id = id, type = ContentType.fromString(type), rawType = type, name = id, poster = "poster-$id", posterShape = PosterShape.POSTER,
        background = background, landscapePoster = landscape, logo = "logo", description = "about", releaseInfo = null,
        imdbRating = null, genres = emptyList()
    )

    private fun handedOver(open: ((String, String, String) -> Unit) -> Unit): TitleHeroArtwork? {
        var art: TitleHeroArtwork? = null
        open { id, type, _ -> art = HeroBackdropState.consumeArtworkForTitle(id, type) }
        return art
    }

    /** The key of a poster's card as Home builds it. */
    private fun homeKey(id: String = "tt1", type: String = "movie", place: Int = 0): String {
        val row = CatalogRow(
            addonId = "scout", addonName = "Scout", addonBaseUrl = "https://a.test", catalogId = "picks", catalogName = "Picks",
            type = ContentType.fromString(type), items = emptyList()
        )
        return buildCatalogItem(poster(id, type = type), row, useLandscapePosters = false, occurrence = place).heroOwnerKey()
    }

    @Test fun aPosterIsKnownByItsHomeCardInEveryPlace() {
        listOf("tt1", "tmdb:7", "odd#3", "a_b").forEach { id ->
            listOf(homeKey(id), homeKey(id, place = 2), homeKey(id) + "#1", homeKey(id, place = 2) + "#4").forEach { key ->
                HeroBackdropState.selectPageArtwork(key, "home-art")
                assertEquals(key, "home-art", handedOver { posterOpener(it)(poster(id), "") }?.backdropUrl)
            }
        }
        listOf(homeKey("tmdb:77"), homeKey("tmdb:7", type = "series"), homeKey("odd#7")).forEach { key ->
            HeroBackdropState.selectPageArtwork(key, "other-art")
            assertEquals(key, "own-art", handedOver { posterOpener(it)(poster("tmdb:7"), "") }?.backdropUrl)
        }
    }

    @Test fun aPosterOpensWithThePictureHomeShowsForIt() {
        HeroBackdropState.selectPageArtwork(homeKey(), "home-art")
        assertEquals("home-art", handedOver { posterOpener(it)(poster(), "") }?.backdropUrl)
        HeroBackdropState.selectPageArtwork(homeKey(place = 2), "home-art")
        HeroBackdropState.updateForPoster(poster(), homeKey(place = 2), enriched = poster(background = "richer-art"))
        assertEquals("home-art", HeroBackdropState.consumeForTitle("tt1", "movie"))
    }

    @Test fun aQuickPressNeverTakesThePictureOfTheTitleBefore() {
        val before = homeKey("tt2")
        HeroBackdropState.selectPageArtwork(before, "other-art")
        assertEquals("own-art", handedOver { posterOpener(it)(poster(), "") }?.backdropUrl)
        HeroBackdropState.selectPageArtwork(before, "other-art")
        HeroBackdropState.updateForPoster(poster(), homeKey(place = 1), enriched = poster(background = "richer-art"))
        assertEquals("richer-art", HeroBackdropState.consumeForTitle("tt1", "movie"))
        HeroBackdropState.selectPageArtwork(homeKey("xtt1"), "other-art")
        assertEquals("own-art", handedOver { posterOpener(it)(poster(), "") }?.backdropUrl)
    }

    @Test fun rightAfterBackTheSamePictureOpensAgain() {
        HeroBackdropState.updateForTitle("tt1", "movie", "home-art")
        assertEquals("home-art", handedOver { posterOpener(it)(poster(), "") }?.backdropUrl)
    }

    @Test fun aPortraitPosterIsNotHandedOverAsABackdrop() {
        HeroBackdropState.reset()
        assertNull(handedOver { posterOpener(it)(poster(background = null), "") }?.backdropUrl)
        assertNull(handedOver { posterOpener(it)(poster(background = "poster-tt1"), "") }?.backdropUrl)
        HeroBackdropState.selectPageArtwork(homeKey(), "poster-tt1")
        assertEquals("own-art", handedOver { posterOpener(it)(poster(), "") }?.backdropUrl)
        HeroBackdropState.reset()
        assertEquals("wide-art", handedOver { posterOpener(it)(poster(background = null, landscape = "wide-art"), "") }?.backdropUrl)
    }

    @Test fun aRowThatOnlyKnowsTheIdHandsOverTheRightPoster() {
        HeroBackdropState.reset()
        val items = listOf(poster("tmdb:7", "film-art"), poster("tmdb:7", "show-art", type = "series"))
        assertEquals("show-art", handedOver { rowPosterOpener(items, it)("tmdb:7", "series", "") }?.backdropUrl)
        var opened: String? = null
        rowPosterOpener(items) { id, _, _ -> opened = id }("tt9", "movie", "")
        assertEquals("tt9", opened)
        assertNull(HeroBackdropState.consumeForTitle("tt9", "movie"))
    }

    /** Every Home layout, its menu, a collection and See all open titles through the shared way. */
    @Test fun noPageOpensATitleFromHomeWithoutItsPicture() {
        val screens = listOf(File("src/main/java/com/nuvio/tv/ui/screens"), File("app/src/main/java/com/nuvio/tv/ui/screens")).first(File::isDirectory)
        val bare = Regex("onNavigateToDetail\\(\\s*(gridItem\\.)?item\\.(id|contentId)")
        listOf(
            "home/ClassicHomeContent.kt", "home/GridHomeContent.kt", "home/ModernHomeRows.kt", "home/HomeScreen.kt",
            "collection/FolderDetailScreen.kt", "CatalogSeeAllScreen.kt"
        ).forEach { file -> assertNull(file, bare.find(File(screens, file).readText())) }
    }

    @Test fun aPictureThatCameAfterFocusIsHandedOverWhenThePageShowsNone() {
        val entry = poster(background = null)
        HeroBackdropState.selectPageArtwork("movie:tt1", null)
        HeroBackdropState.updateForPoster(entry, enriched = entry.copy(background = "loaded-art"))
        assertEquals("loaded-art", HeroBackdropState.consumeForTitle("tt1", "movie"))
        HeroBackdropState.selectPageArtwork("movie:tt1", "shown-art")
        HeroBackdropState.updateForPoster(entry, enriched = entry.copy(background = "loaded-art"))
        assertEquals("shown-art", HeroBackdropState.consumeForTitle("tt1", "movie"))
    }

    @Test fun theNavigationNeverDropsAPictureHandedOver() {
        val nav = listOf(File("src/main/java/com/nuvio/tv"), File("app/src/main/java/com/nuvio/tv")).first(File::isDirectory)
        val source = File(nav, "ui/navigation/NuvioNavHost.kt").readText()
        val bare = Regex("Detail\\.createRoute\\((itemId = )?(itemId|id), (itemType = )?(itemType|type|row\\.apiType)(, (addonBaseUrl|null))?\\)")
        assertNull(bare.find(source))
    }

    @Test fun theMenuOfAPosterHandsOverItsPictureOnlyForThatPoster() {
        val menu = { open: (String, String, String) -> Unit -> rowPosterOpener(listOf(poster()), open) }
        assertEquals("own-art", handedOver { menu(it)("tt1", "movie", "") }?.backdropUrl)
        HeroBackdropState.reset()
        assertNull(handedOver { menu(it)("tt2", "movie", "") }?.backdropUrl)
    }

    @Test fun aCardNeverTakesThePictureOfAnotherOne() {
        HeroBackdropState.selectPageArtwork(card(episode = 3).heroOwnerKey(), "other-art")
        HeroBackdropState.updateForCard(card())
        assertEquals("card-art", HeroBackdropState.consumeForTitle("tt1", "series"))
        HeroBackdropState.selectPageArtwork("cw_tt2|1:2", "other-art")
        HeroBackdropState.updateForCard(card(backdrop = null))
        assertNull(HeroBackdropState.consumeForTitle("tt1", "series"))
    }
}
