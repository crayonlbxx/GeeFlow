package app.geeflow.data.brew.provider

import app.geeflow.data.brew.model.BrewProgram
import app.geeflow.data.brew.model.Condition
import app.geeflow.data.brew.model.validate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DefaultBrewProfileProviderTest {
    private val provider = DefaultBrewProfileProvider()

    @Test
    fun `bundled defaults match the active hosted catalog snapshot`() {
        val profiles = provider.getDefaultProfiles(1)

        assertEquals(55L, DEFAULT_PROFILE_CATALOG_REVISION)
        assertEquals(15, profiles.size)
        assertEquals(
            listOf(
                "Blooming Espresso",
                "Cremina",
                "Filter 2.0",
                "Hendon 6 Bar Decline (No Scale)",
                "Classic 9 Bar + Preinfusion",
                "Gentle & Sweet",
                "Londinium - med/dark",
                "Espresso Lungo",
                "Hendon 6 Bar Decline",
                "Classic 9 Bar",
                "Pre infusion - light",
                "Adaptive v2 - med/light",
                "Turbo Shot",
                "Rao Allongé",
                "Londinium",
            ),
            profiles.map { it.name },
        )
        assertTrue(profiles.all { it.userId == 1L })
        assertTrue(profiles.all { it.program.version == 1 })
        assertTrue(profiles.all { runCatching { it.program.validate() }.isSuccess })
        assertEquals(Condition.Weight(36f), profiles.single { it.name == "Adaptive v2 - med/light" }.finishCondition)
        assertFalse(profiles.any { "(LITA, No Scale)" in it.name })
    }

    @Test
    fun `profile programs survive serialization`() {
        val profile = provider.getDefaultProfiles(1).first()
        val json = Json { encodeDefaults = true }
        val encoded = json.encodeToString<BrewProgram>(profile.program)

        assertEquals(profile.program, json.decodeFromString<BrewProgram>(encoded))
    }
}
