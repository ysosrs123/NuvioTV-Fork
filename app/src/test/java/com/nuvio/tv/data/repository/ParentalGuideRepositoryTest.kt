package com.nuvio.tv.data.repository

import com.nuvio.tv.data.remote.api.ImdbApiParentsGuideResponse
import com.nuvio.tv.data.remote.api.ParentalGuideApi
import com.squareup.moshi.Moshi
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import retrofit2.Response

class ParentalGuideRepositoryTest {

    private val adapter = Moshi.Builder().build().adapter(ImdbApiParentsGuideResponse::class.java)

    @Test
    fun `a severity level without a vote count does not drop the guide`() = runBlocking {
        val body = adapter.fromJson(
            """
            {"parentsGuide":[
              {"category":"VIOLENCE","severityBreakdowns":[
                {"severityLevel":"none","voteCount":3},
                {"severityLevel":"mild","voteCount":10},
                {"severityLevel":"moderate","voteCount":42},
                {"severityLevel":"severe"}
              ]},
              {"category":"PROFANITY","severityBreakdowns":[
                {"severityLevel":"none","voteCount":20},
                {"severityLevel":"mild"}
              ]}
            ]}
            """.trimIndent()
        )!!
        val api = mockk<ParentalGuideApi>()
        coEvery { api.getParentsGuide("tt1985966") } returns Response.success(body)

        val result = ParentalGuideRepository(api).getParentalGuide("tt1985966")

        assertEquals("moderate", result?.violence)
        assertNull(result?.profanity)
    }

    @Test
    fun `a few scattered votes are not shown, a few that agree still are`() = runBlocking {
        val body = adapter.fromJson(
            """
            {"parentsGuide":[
              {"category":"VIOLENCE","severityBreakdowns":[
                {"severityLevel":"none","voteCount":2},
                {"severityLevel":"mild","voteCount":2},
                {"severityLevel":"moderate"},
                {"severityLevel":"severe","voteCount":3}
              ]},
              {"category":"FRIGHTENING_INTENSE_SCENES","severityBreakdowns":[
                {"severityLevel":"none","voteCount":1},
                {"severityLevel":"mild","voteCount":2},
                {"severityLevel":"moderate","voteCount":2},
                {"severityLevel":"severe","voteCount":3}
              ]},
              {"category":"PROFANITY","severityBreakdowns":[
                {"severityLevel":"none","voteCount":2},
                {"severityLevel":"mild","voteCount":4},
                {"severityLevel":"moderate","voteCount":1},
                {"severityLevel":"severe","voteCount":1}
              ]},
              {"category":"ALCOHOL_DRUGS","severityBreakdowns":[
                {"severityLevel":"none","voteCount":3},
                {"severityLevel":"mild","voteCount":4},
                {"severityLevel":"moderate","voteCount":2},
                {"severityLevel":"severe","voteCount":3}
              ]}
            ]}
            """.trimIndent()
        )!!
        val api = mockk<ParentalGuideApi>()
        coEvery { api.getParentsGuide("tt0473584") } returns Response.success(body)

        val result = ParentalGuideRepository(api).getParentalGuide("tt0473584")

        assertNull(result?.violence)
        assertNull(result?.frightening)
        assertEquals("mild", result?.profanity)
        assertEquals("mild", result?.alcohol)
    }

    @Test
    fun `ranked entries put the worst level first and keep the category order within a level`() {
        val guide = ParentalGuideResult(
            nudity = "mild",
            violence = "Moderate",
            profanity = "severe",
            alcohol = null,
            frightening = "moderate"
        )

        val ranked = guide.rankedEntries()

        assertEquals(
            listOf(
                ParentalGuideEntry(ParentalGuideCategory.PROFANITY, "severe"),
                ParentalGuideEntry(ParentalGuideCategory.VIOLENCE, "moderate"),
                ParentalGuideEntry(ParentalGuideCategory.FRIGHTENING, "moderate"),
                ParentalGuideEntry(ParentalGuideCategory.NUDITY, "mild")
            ),
            ranked
        )
    }

    @Test
    fun `a guide with nothing rated gives no entries`() {
        assertEquals(emptyList<ParentalGuideEntry>(), ParentalGuideResult().rankedEntries())
    }
}
