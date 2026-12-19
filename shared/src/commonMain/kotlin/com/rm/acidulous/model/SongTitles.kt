package com.rm.acidulous.model

import kotlin.random.Random

/**
 * Random song titles for the name field's dice: about half single words
 * (Squelch, Smoulder), half two words (Copper Tide, Night Static). In French
 * the adjective follows the noun and takes the noun's gender (Marée Cuivrée).
 *
 * Remembers the last [RECENT] titles it gave and doesn't give them again.
 * Not thread safe; the UI calls it on its own thread.
 */
class SongTitles(private val random: Random = Random.Default) {
    private val recent = ArrayDeque<String>()

    /** A new title, in French when [french], never one [taken] says is in use. */
    fun next(french: Boolean = false, taken: (String) -> Boolean = { false }): String {
        var title = make(french)
        // The lists give tens of thousands of titles, so a few tries is plenty.
        repeat(50) {
            if (title !in recent && !taken(title)) return title.also(::remember)
            title = make(french)
        }
        return title.also(::remember)
    }

    private fun remember(title: String) {
        recent.addLast(title)
        while (recent.size > RECENT) recent.removeFirst()
    }

    private fun make(french: Boolean): String =
        if (french) makeFrench() else makeEnglish()

    private fun makeEnglish(): String {
        if (random.nextBoolean()) return EN_SINGLE.random(random)
        // Mostly "adjective noun", sometimes "noun noun".
        val first = if (random.nextInt(4) == 0) EN_NOUNS.random(random) else EN_ADJECTIVES.random(random)
        var noun = EN_NOUNS.random(random)
        while (noun == first) noun = EN_NOUNS.random(random)
        return "$first $noun"
    }

    private fun makeFrench(): String {
        if (random.nextBoolean()) return FR_SINGLE.random(random)
        val noun = FR_NOUNS.random(random)
        val feminine = noun.startsWith("f:")
        val adjective = FR_ADJECTIVES.random(random).split('/').let { if (feminine) it.last() else it.first() }
        return "${noun.substring(2)} ${titleCase(adjective)}"
    }

    companion object {
        /** How many of the last titles aren't given again. */
        const val RECENT = 8

        /** One for the app, so the dice doesn't repeat itself from one dialog to the next. */
        val shared = SongTitles()

        /** Each word's first letter in capitals. */
        fun titleCase(text: String): String =
            text.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }

        val EN_SINGLE = listOf(
            "Squelch", "Smoulder", "Drizzle", "Hum", "Rattle", "Flicker", "Static", "Drift", "Murmur", "Sizzle",
            "Rumble", "Shimmer", "Thaw", "Haze", "Glimmer", "Clatter", "Sputter", "Whirr", "Crackle", "Ember",
            "Ripple", "Gust", "Undertow", "Monsoon", "Squall", "Sleet", "Mist", "Dusk", "Ozone", "Rust",
            "Chrome", "Gravel", "Tarmac", "Pylon", "Turbine", "Piston", "Gearbox", "Dynamo", "Relay", "Diode",
            "Coil", "Siren", "Beacon", "Furnace", "Kiln", "Foundry", "Forge", "Anvil", "Slipstream", "Freefall",
            "Tumble", "Spiral", "Glide", "Lurch", "Sway", "Stagger", "Throb", "Stutter", "Wobble", "Wander",
            "Swerve", "Plunge", "Surge", "Sprawl", "Ricochet", "Hover", "Skim", "Shuffle", "Strut", "Slink",
            "Swirl", "Whorl", "Eddy", "Vortex", "Riptide", "Brine", "Silt", "Lichen", "Moss", "Bramble",
            "Thistle", "Nettle", "Quartz", "Basalt", "Obsidian", "Flint", "Cinder", "Soot", "Smog", "Steam",
            "Vapour", "Frost", "Hail", "Downpour", "Cloudburst", "Heatwave", "Tundra", "Marsh", "Mire", "Estuary",
            "Jetty", "Causeway", "Overpass", "Junction", "Terminal", "Hangar", "Silo", "Gantry", "Conveyor", "Treadmill",
            "Metronome", "Resonator", "Overdrive", "Fuzz", "Drone", "Hiss", "Fizz", "Crunch", "Grind", "Clank",
            "Twang", "Thud", "Bleep", "Blip", "Glitch", "Flutter", "Afterglow", "Daybreak", "Nightfall", "Moonrise",
            "Sundown", "Solstice", "Equinox", "Meridian", "Mirage", "Lull", "Swelter", "Quiver", "Tremor", "Aftershock",
            "Splinter", "Tangle", "Lattice", "Prism", "Halo", "Corona", "Pulsar", "Filament", "Argon", "Zinc",
        )

        val EN_ADJECTIVES = listOf(
            "Copper", "Iron", "Rusty", "Hollow", "Silent", "Electric", "Velvet", "Neon", "Amber", "Crimson",
            "Cobalt", "Silver", "Golden", "Distant", "Broken", "Frozen", "Molten", "Liquid", "Hazy", "Misty",
            "Faded", "Bright", "Pale", "Deep", "Slow", "Late", "Restless", "Sleepless", "Endless", "Hidden",
            "Secret", "Quiet", "Heavy", "Weightless", "Burnt", "Salt", "Paper", "Glass", "Concrete", "Rubber",
            "Chrome", "Magnetic", "Analogue", "Elastic", "Tangled", "Drifting", "Falling", "Rising", "Spinning", "Humming",
            "Sleeping", "Waking", "Midnight", "Morning", "Night", "Winter", "Summer", "Autumn", "Northern", "Coastal",
            "Lunar", "Solar", "Tidal", "Gentle", "Bitter", "Acid", "Feral", "Murky", "Dusty", "Sunken",
            "Stray", "Wandering", "Static", "Signal", "Plastic", "Orbital", "Rainy", "Foggy", "Wired", "Sodium",
        )

        val EN_NOUNS = listOf(
            "Tide", "Static", "Signal", "Engine", "Harbour", "River", "Garden", "Highway", "Machine", "Mirror",
            "Window", "Lantern", "Circuit", "Factory", "Station", "Satellite", "Echo", "Shadow", "Season", "Weather",
            "Rain", "Thunder", "Cloud", "Storm", "Wave", "Current", "Ocean", "Desert", "Forest", "Canyon",
            "Valley", "Mountain", "Island", "Shore", "Bridge", "Tower", "Tunnel", "Avenue", "Alley", "Market",
            "Motel", "Diner", "Arcade", "Radio", "Antenna", "Cable", "Wire", "Spark", "Flame", "Smoke",
            "Dust", "Stone", "Bone", "Feather", "Silk", "Ribbon", "Thread", "Needle", "Compass", "Clock",
            "Bell", "Drum", "Pulse", "Dream", "Fever", "Memory", "Ghost", "Wolf", "Fox", "Crow",
            "Heron", "Moth", "Beetle", "Hornet", "Swarm", "Orchid", "Lotus", "Cactus", "Bloom", "Root",
            "Seed", "Harvest", "Orchard", "Meadow", "Lagoon", "Reef", "Comet", "Planet", "Moon", "Sun",
            "Orbit", "Galaxy", "Nebula", "Gravity", "Voltage", "Frequency", "Rhythm", "Groove", "Loop", "Pattern",
            "Motor", "Reactor", "Mill", "Workshop", "Garage", "Basement", "Rooftop", "Skyline", "Horizon", "Sunset",
            "Daylight", "Twilight", "Hour", "Parade", "Carnival", "Ritual", "Telegraph", "Postcard", "Letter", "Lullaby",
        )

        /** Ready in title case. */
        val FR_SINGLE = listOf(
            "Grésil", "Bourdon", "Ronron", "Fracas", "Crépitement", "Murmure", "Frisson", "Lueur", "Dégel", "Brume",
            "Bruine", "Averse", "Rafale", "Bourrasque", "Giboulée", "Grêle", "Givre", "Verglas", "Mousson", "Crachin",
            "Brouillard", "Ozone", "Rouille", "Chrome", "Gravier", "Bitume", "Pylône", "Turbine", "Piston", "Dynamo",
            "Relais", "Diode", "Bobine", "Sirène", "Balise", "Fournaise", "Fonderie", "Forge", "Enclume", "Sillage",
            "Culbute", "Spirale", "Vertige", "Embardée", "Roulis", "Tangage", "Houle", "Ressac", "Remous", "Tourbillon",
            "Vortex", "Saumure", "Limon", "Lichen", "Mousse", "Fougère", "Ronce", "Chardon", "Ortie", "Quartz",
            "Basalte", "Obsidienne", "Silex", "Suie", "Cendres", "Vapeur", "Tonnerre", "Éclair", "Déluge", "Canicule",
            "Toundra", "Marécage", "Tourbière", "Estuaire", "Jetée", "Digue", "Passerelle", "Métro", "Carrefour", "Terminus",
            "Hangar", "Silo", "Treuil", "Métronome", "Résonance", "Larsen", "Saturation", "Sifflement", "Pétillement", "Craquement",
            "Cliquetis", "Grincement", "Fêlure", "Éclat", "Écume", "Lisière", "Crépuscule", "Aurore", "Aube", "Minuit",
            "Solstice", "Équinoxe", "Méridien", "Mirage", "Accalmie", "Torpeur", "Secousse", "Réplique", "Fissure", "Écharde",
            "Dédale", "Nœud", "Treillis", "Prisme", "Halo", "Nébuleuse", "Comète", "Météore", "Pulsar", "Aimant",
            "Filament", "Argon", "Cobalt", "Étain", "Zinc", "Ressort", "Rouage", "Engrenage", "Courroie", "Soufflet",
            "Braise", "Tison", "Fumerolle", "Volute", "Ricochet", "Glissade", "Dérive", "Errance", "Flânerie", "Vacarme",
            "Tintamarre", "Charivari", "Rengaine", "Sursaut", "Ruissellement", "Clapotis", "Scintillement", "Pénombre", "Rosée", "Embrun",
        )

        /** "m:" or "f:" for the noun's gender, then the noun in title case. */
        val FR_NOUNS = listOf(
            "f:Marée", "f:Pluie", "f:Tempête", "f:Vague", "f:Rivière", "f:Forêt", "f:Montagne", "f:Île", "f:Plage", "f:Côte",
            "f:Tour", "f:Route", "f:Ruelle", "f:Usine", "f:Gare", "f:Radio", "f:Antenne", "f:Étincelle", "f:Flamme", "f:Fumée",
            "f:Poussière", "f:Pierre", "f:Plume", "f:Soie", "f:Aiguille", "f:Boussole", "f:Horloge", "f:Cloche", "f:Fièvre", "f:Mémoire",
            "f:Ombre", "f:Lune", "f:Étoile", "f:Comète", "f:Planète", "f:Orbite", "f:Galaxie", "f:Tension", "f:Fréquence", "f:Boucle",
            "f:Machine", "f:Saison", "f:Heure", "f:Nuit", "f:Aube", "f:Lumière", "f:Onde", "f:Racine", "f:Graine", "f:Récolte",
            "f:Prairie", "f:Lagune", "f:Ville", "f:Fenêtre", "f:Lanterne", "f:Rue", "f:Mer", "f:Neige", "f:Glace", "f:Vapeur",
            "f:Danse", "f:Fête", "f:Parade", "f:Fanfare", "f:Berceuse", "f:Lettre",
            "m:Signal", "m:Moteur", "m:Port", "m:Fleuve", "m:Jardin", "m:Miroir", "m:Circuit", "m:Satellite", "m:Écho", "m:Orage",
            "m:Nuage", "m:Tonnerre", "m:Courant", "m:Océan", "m:Désert", "m:Canyon", "m:Vallon", "m:Rivage", "m:Pont", "m:Tunnel",
            "m:Boulevard", "m:Marché", "m:Néon", "m:Câble", "m:Fil", "m:Feu", "m:Verre", "m:Ruban", "m:Tambour", "m:Pouls",
            "m:Cœur", "m:Rêve", "m:Souvenir", "m:Fantôme", "m:Loup", "m:Renard", "m:Corbeau", "m:Héron", "m:Papillon", "m:Essaim",
            "m:Verger", "m:Marais", "m:Récif", "m:Soleil", "m:Horizon", "m:Rythme", "m:Moulin", "m:Atelier", "m:Garage", "m:Toit",
            "m:Matin", "m:Soir", "m:Hiver", "m:Été", "m:Automne", "m:Carnaval", "m:Rituel", "m:Télégraphe", "m:Vent", "m:Sable",
            "m:Métal", "m:Cuivre", "m:Acier", "m:Velours", "m:Train", "m:Quai", "m:Phare", "m:Volcan", "m:Glacier",
        )

        /** Masculine/feminine, or one form for both, in lower case. */
        val FR_ADJECTIVES = listOf(
            "cuivré/cuivrée", "rouillé/rouillée", "creux/creuse", "silencieux/silencieuse", "électrique", "ambré/ambrée", "pourpre",
            "argenté/argentée", "doré/dorée", "lointain/lointaine", "brisé/brisée", "gelé/gelée", "liquide", "brumeux/brumeuse",
            "pâle", "sombre", "profond/profonde", "lent/lente", "tardif/tardive", "solitaire", "inquiet/inquiète", "caché/cachée",
            "secret/secrète", "tranquille", "lourd/lourde", "brûlé/brûlée", "salé/salée", "sucré/sucrée", "magnétique",
            "analogique", "élastique", "emmêlé/emmêlée", "errant/errante", "flottant/flottante", "endormi/endormie",
            "éveillé/éveillée", "nocturne", "hivernal/hivernale", "estival/estivale", "automnal/automnale", "boréal/boréale",
            "austral/australe", "côtier/côtière", "urbain/urbaine", "lunaire", "solaire", "sauvage", "doux/douce", "amer/amère",
            "acide", "trouble", "poussiéreux/poussiéreuse", "boueux/boueuse", "englouti/engloutie", "vagabond/vagabonde",
            "fragile", "immobile", "fiévreux/fiévreuse", "mécanique", "chromé/chromée", "rouge", "bleu/bleue", "vert/verte",
            "noir/noire", "blanc/blanche", "gris/grise", "fauve", "brûlant/brûlante", "glacé/glacée", "tiède", "humide",
            "aride", "vif/vive", "oublié/oubliée", "perdu/perdue", "ancien/ancienne", "étrange", "voilé/voilée", "fêlé/fêlée",
            "orageux/orageuse", "pluvieux/pluvieuse", "radieux/radieuse", "cosmique", "statique",
        )
    }
}
