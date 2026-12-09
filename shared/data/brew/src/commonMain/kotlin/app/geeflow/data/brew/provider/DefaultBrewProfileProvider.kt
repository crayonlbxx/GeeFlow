package app.geeflow.data.brew.provider

import app.geeflow.data.brew.model.BrewProfile
import app.geeflow.data.brew.model.BrewProgram
import app.geeflow.data.brew.model.Condition
import app.geeflow.data.brew.model.SingleDoseSettings
import app.geeflow.data.brew.model.validate
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.koin.core.annotation.Factory

@Factory
class DefaultBrewProfileProvider {
    fun getDefaultProfiles(userId: Long): List<BrewProfile> = templates.map { it.copy(userId = userId) }

    fun standardizedDescription(name: String, description: String): String? {
        val canonicalName = when (name.trim().lowercase()) {
            "adaptive v2 (lita, no scale)", "adaptive v2" -> "Adaptive v2 - med/light"
            "londinium - med/dark" -> "Londinium - med/dark"
            else -> name.trim()
        }
        val template = templates.firstOrNull { it.name.equals(canonicalName, ignoreCase = true) } ?: return null
        if (description == template.description) return null
        // Update only the exact former bundled descriptions; preserve user-written text.
        val oldFortySecondDescription = when (canonicalName) {
            "Blooming Espresso" -> template.description.removeSuffix(".") + " · Limit: 40 s cap can stop before extraction."
            "Cremina" -> template.description.replace(", source temperatures are omitted. LITA", ", source temperatures are omitted, and the 40 s GeeFlow limit can cut the taper short. LITA")
            else -> null
        }
        if (description == oldFortySecondDescription) return template.description
        if (canonicalName == "Adaptive v2 - med/light" && description in adaptiveLegacyDescriptions) {
            return template.description
        }
        val legacyDescription = legacyDescriptions[canonicalName] ?: return null
        return template.description.takeIf { description == legacyDescription }
    }

    private val templates: List<BrewProfile> by lazy {
        val seeds = profileJson.decodeFromString<List<DefaultProfileSeed>>(DEFAULT_PROFILE_CATALOG_JSON)
        require(seeds.isNotEmpty()) { "The bundled starter profile catalog is empty" }
        seeds.mapIndexed { position, seed ->
            seed.toBrewProfile(userId = 0, position = position).also { it.program.validate() }
        }
    }

    @Serializable
    private data class DefaultProfileSeed(
        val name: String,
        val description: String,
        val finishCondition: Condition? = null,
        val autoLinkOpen: Boolean = false,
        val singleDoseSettings: SingleDoseSettings = SingleDoseSettings(),
        val program: BrewProgram,
    ) {
        fun toBrewProfile(userId: Long, position: Int) = BrewProfile(
            userId = userId,
            name = name,
            description = description,
            finishCondition = finishCondition,
            autoLinkOpen = autoLinkOpen,
            singleDoseSettings = singleDoseSettings,
            program = program,
            position = position,
            intendedRatio = (program as? BrewProgram.Phases)?.recipe?.settings?.ratio ?: 2f,
        )
    }

    private companion object {
        val profileJson = Json { ignoreUnknownKeys = true }

        val adaptiveLegacyDescriptions = setOf(
            "This profile aims to unite the best practices in espresso extraction that we have learned so far with the Decent. It unites Brakel's Londonium, Rao's Blooming and Gagné's Adaptive profiles. The flow rate during extraction will automatically adjust itself from the flow rate actually happening during the Pressurize step and then gently increase it from there.  A 15g dose is typical.  Aim for a flow rate around 1.5 ml/s at the Pressurize step. 15g in, 33g out, in 32 seconds is a typical recipe for a medium roast.  Grind fine enough to keep dripping during preinfusion to around 4g. If you have a bluetooth scale, you can keep track of how much dripping into the cup there is before the ramp stage.  4 grams of total dripping, within 1 gram, seems to give the best tasting results. Try adusting your grind and dose to get that amount, and see if you like how it tastes.",
            "Light to medium\n\nA 15g dose is typical.  Aim for a flow rate around 1.5 ml/s at the Pressurize step.\n5g in, 33g out, in 32 seconds is a typical recipe for a medium roast.  \nGrind fine enough to keep dripping during preinfusion to around 4g within 1 gram, seems to give the best tasting results",
        )

        val legacyDescriptions = mapOf(
            "Blooming Espresso" to "Flow preinfusion, 30s bloom pause, then 2.2 ml/s extraction",
            "Cremina" to "Lever-style: gentle preinfusion, 9 bar peak with declining pressure",
            "Filter 2.0" to "Batch filter style: constant 3 ml/s flow through paper filter",
            "Gentle & Sweet" to "Low 6 bar peak declining to 4 bar, forgiving and smooth",
            "Londinium" to "Spring lever: 3 bar infusion, 9.5 bar peak, declining to 4.5 bar",
            "Rao Allongé" to "High flow rate (4.5 ml/s) for light roasts, 90g out",
            "Turbo Shot" to "Fast 6 bar extraction for coarse grind, 15s shot",
        )
    }
}
