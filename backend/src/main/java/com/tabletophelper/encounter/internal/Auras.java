package com.tabletophelper.encounter.internal;

import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.state.AreaPrompt;
import com.tabletophelper.encounter.state.WildShapeForm;
import com.tabletophelper.monster.MonsterTemplates;
import com.tabletophelper.rules.Ability;
import com.tabletophelper.rules.Dice;
import com.tabletophelper.rules.grid.CreatureSize;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A creature's auras and the other traits that reach creatures by distance (D246 phase 5), read from its stat block's
 * traits (the monster action data, or a Tasha's spirit's own templates) each time they are needed:
 * <ul>
 *     <li>a creature that starts its turn within N feet of it, as a ghast's Stench (MM p.148), the Atropal's Negative
 *     Energy Aura (ToA p.214) and a Putrid undead spirit's Festering Aura (TCE p.114);</li>
 *     <li>each creature within N feet at the start of its own turns, as a Star Spawn aberrant spirit's Whispering Aura
 *     (TCE p.109) and the Lonely's Psychic Leech (MTF p.232);</li>
 *     <li>each creature within N feet when it dies, as a draconian's Death Throes (DSotDQ p.196) and a mephit's Death
 *     Burst (MM p.215);</li>
 *     <li>a creature that touches it or hits it with a melee attack while within N feet, as an azer's Heated Body (MM
 *     p.22) and a fire elemental's Fire Form (MM p.125).</li>
 * </ul>
 * One trait may say several of these: a balor's Fire Aura burns each creature within 5 feet at the start of the balor's
 * turns and a creature that touches or hits it (MM p.55), so it is read as two auras, each from its own sentences.
 * <p>
 * What it does is read as one save, damage and conditions where the text says so plainly, with how the conditions end
 * (a turn's start or end, a duration, a save repeated at the end of each turn, or taking damage). Anything else is left
 * as a reminder for the DM: a choice the creature makes (Stony Lethargy, TCE p.111), a gaze that needs sight, a burst
 * that picks its targets (an aurak's Death Throes, DSotDQ p.196) or comes later (a kobold underling's Messy End, EGW),
 * damage dealt on later turns (a kapak's acid), and a condition whose end can't be read, so that one click never gives
 * a condition that lasts until removed by accident. The creatures a trait leaves alone ("other than a troglodyte", "a
 * Medium or smaller creature", "unless the creature is a Construct or an Undead") are read too ({@link Aura#spares}).
 * A creature's immunity for a time after a success (a ghast's Stench, 24 hours) is the DM's to remember.
 */
final class Auras {

    private static final String FEET = "(\\d+)[ -]f(?:ee|oo)t";
    private static final Pattern STARTS_WITHIN = Pattern.compile(
            "starts? (?:its|their|his|her) turn within " + FEET, Pattern.CASE_INSENSITIVE);
    private static final Pattern ENDS_WITHIN = Pattern.compile(
            "ends? (?:its|their|his|her) turn within " + FEET, Pattern.CASE_INSENSITIVE);
    private static final Pattern OWN_TURN_START = Pattern.compile(
            "at the start of each of [^.]{0,60}?turns?,? (?:each|every|any) (?:other )?creature within " + FEET,
            Pattern.CASE_INSENSITIVE);
    // "When the mephit dies", "The gas spore explodes when it drops to 0 hit points"; not "If the target dies"
    private static final Pattern DIES = Pattern.compile(
            "(?:when|if|after) (?:it|(?:he|she)|the (?!target\\b|creature\\b|wielder\\b)[\\w' -]{1,40}?) (?:dies|is "
                    + "killed|is reduced to 0 hit points|drops to 0 hit points)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DEATH_NAME = Pattern.compile("death (?:throes|burst|scream)|dying burst",
            Pattern.CASE_INSENSITIVE);
    // A burst's reach: "Each creature within 5 feet", "any creature within 10 feet", "Each Medium or smaller creature
    // within 5 feet", "Each creature hostile to the draconian within 10 feet"; or the radius it bursts in, "explodes in
    // a 20-foot-radius sphere centered on itself"
    private static final Pattern BURST = Pattern.compile(
            "(?:each|every|any)(?: other)?(?: (?:tiny|small|medium|large|huge)(?: or (?:smaller|larger))?)? creatures?"
                    + "(?: hostile to [\\w' -]{1,40}?)? within " + FEET + "|\\b(\\d+)[ -]foot[ -]radius",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern WITHIN = Pattern.compile("within " + FEET, Pattern.CASE_INSENSITIVE);
    private static final Pattern TOUCHES = Pattern.compile(
            "touches (?:it|him|her|the [\\w' -]{1,40}?) or hits (?:it|him|her) with a melee attack"
                    + "(?: while within " + FEET + ")?", Pattern.CASE_INSENSITIVE);
    private static final Pattern SAVE = Pattern.compile(
            "DC (\\d+) (Strength|Dexterity|Constitution|Intelligence|Wisdom|Charisma) sav(?:ing throw|e)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SAVE_AGAINST = Pattern.compile(
            "(Strength|Dexterity|Constitution|Intelligence|Wisdom|Charisma) saving throw against DC (\\d+)",
            Pattern.CASE_INSENSITIVE);
    // The stat block's {@dc 11} written as a bare number: "must make a 11 Dexterity saving throw"
    private static final Pattern BARE_DC = Pattern.compile(
            "\\b(?:a|an) (\\d+) (Strength|Dexterity|Constitution|Intelligence|Wisdom|Charisma) (saving throw|save)\\b");
    private static final Pattern DAMAGE = Pattern.compile(
            "(?:\\d+ \\()?(\\d+d\\d+(?:\\s*[+-]\\s*\\d+)?)\\)? (acid|bludgeoning|cold|fire|force|lightning|necrotic|"
                    + "piercing|poison|psychic|radiant|slashing|thunder) damage", Pattern.CASE_INSENSITIVE);
    private static final String CONDITION_NAMES = "blinded|charmed|deafened|frightened|incapacitated|paralyzed|"
            + "petrified|poisoned|prone|restrained|stunned|unconscious";
    // A condition the trait gives: "or be poisoned", "becomes charmed", "is frightened", "fall unconscious", "have the
    // frightened condition"; not "doesn't have the incapacitated condition" or "isn't stunned"
    private static final Pattern GIVES = Pattern.compile(
            "(?<!n't )(?<!not )\\b(?:be|become|becomes|is|are|fall|falls|knocked|have the|has the|have|has)"
                    + "(?: magically)? (" + CONDITION_NAMES + ")\\b", Pattern.CASE_INSENSITIVE);
    private static final Set<String> CONDITIONS = Set.of(CONDITION_NAMES.split("\\|"));

    // How a condition ends
    private static final Pattern UNTIL_START_NEXT = Pattern.compile(
            "until the start of (?:its|their|the creature's|the target's|that creature's) next turn");
    private static final Pattern UNTIL_END_NEXT = Pattern.compile(
            "until the end of (?:its|their|the creature's|the target's|that creature's) next turn");
    private static final Pattern UNTIL_END_THIS = Pattern.compile("until the end of (?:the|its|that|this) turn");
    private static final Pattern UNTIL_END_SOURCE_NEXT = Pattern.compile(
            "until the end of (?:the [\\w' -]{1,40}?'s|his|her) next turn");
    private static final Pattern UNTIL = Pattern.compile("\\buntil\\b");
    private static final Pattern FOR_TIME = Pattern.compile(
            "\\bfor (1|one|\\d+) (minute|minutes|round|rounds|hour|hours)\\b");
    private static final Pattern REPEATS = Pattern.compile(
            "repeat the sav(?:ing throw|e)(?: [^.]{0,10})? (?:at the end of each of "
                    + "(?:its|their|the [\\w' -]{1,40}?'s) turns?|on each of its turns)"
                    + "|at the end of each of (?:its|their) turns?, (?:it|the creature) can repeat the sav");
    private static final Pattern REPEATS_ON_DAMAGE = Pattern.compile(
            "whenever [^.]{0,60}deals damage to [^.]{0,60}repeat the sav");
    private static final Pattern ENDS_ON_DAMAGE = Pattern.compile(
            "ends if it takes damage|until it takes damage|ends (?:on it )?if (?:it|the creature) takes any damage");

    // What leaves a trait to the DM
    private static final Pattern REMINDER = Pattern.compile(
            "can force|can magically force|can see each other|can see the [\\w' -]{1,40}?'s (?:central )?eyes"
                    + "|able to see the [\\w' -]{1,40}?'s eyes|avert its eyes|can choose|of (?:its|his|her|the [\\w' -]"
                    + "{1,40}?'s) choice|closest creature"
                    + "|up to (?:one|two|three|four|five|six|\\d+) (?:other )?creatures"
                    + "|rounds? after it dies|within \\d+ feet of (?:two|three|four|five|six|\\d+) or more"
                    + "|while [a-z]+ in this way|rolls? a d\\d+|repeat the saving throw at the end of its next turn"
                    + "|damage at the (?:start|end) of each of its turns");
    // The trait's creature is incapacitated, and the trait does nothing: "if the basilisk isn't incapacitated", "unless
    // Bel is incapacitated", "As long as the archon doesn't have the incapacitated condition"; not a corpse flower's
    // "the creature is incapacitated until the end of the turn", which is what its Stench of Death does
    private static final Pattern NEEDS_CAPABLE = Pattern.compile(
            "(?:isn't|is not|doesn't have the|does not have the|if (?:he|she|it|they) (?:is|are)"
                    + "|unless [^.,]{1,40}? is) incapacitated", Pattern.CASE_INSENSITIVE);
    private static final Pattern HOSTILE = Pattern.compile(
            "creatures? hostile to|\\b(?:an|each|any) enem(?:y|ies)\\b|\\bany hostile creature",
            Pattern.CASE_INSENSITIVE);

    // The creatures a trait leaves alone or reaches alone
    private static final Pattern OTHER_THAN = Pattern.compile(
            "(?:creatures?,? |, )other than (?:a |an )?([a-z][a-z -]*?)"
                    + "(?: or (?:a |an )?([a-z][a-z -]*?))?(?:,| that\\b)|\\(except an? ([a-z-]+)\\)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NON = Pattern.compile("\\bnon-([a-z]+) creature", Pattern.CASE_INSENSITIVE);
    private static final Pattern ISNT_A = Pattern.compile("that (?:isn't|is not) an? ([a-z]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern UNLESS_IS = Pattern.compile(
            "unless the creature is (?:an? )?([a-z]+)(?: or (?:an? )?([a-z]+))?", Pattern.CASE_INSENSITIVE);
    private static final String TYPES_WORDS = "aberrations|beasts|celestials|constructs|dragons|elementals|fey"
            + "|fiends|giants|humanoids|monstrosities|oozes|plants|undead";
    private static final String TYPES = "aberration|beast|celestial|construct|dragon|elemental|fey|fiend|giant|humanoid"
            + "|monstrosity|ooze|plant|undead";
    private static final Pattern ONLY = Pattern.compile(
            "\\b(?:any|each) (" + TYPES + ")(?: or (" + TYPES + "))?(?: \\([^)]*\\)|, other than [^,]{1,40},)? that",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern IMMUNE_KINDS = Pattern.compile(
            "to which ([a-z]+) are immune|\\b([a-z]+) and ([a-z]+) ignore this effect|\\b(" + TYPES_WORDS
                    + ") are immune to this", Pattern.CASE_INSENSITIVE);
    private static final Pattern LARGEST = Pattern.compile(
            "\\beach (tiny|small|medium|large|huge) or smaller creature", Pattern.CASE_INSENSITIVE);

    private Auras() {
    }

    /**
     * Which creatures a trait leaves alone (D246 phase 5): those of a kind it names as unaffected ("other than a
     * devil", "that isn't a demon", "non-eladrin"), all but those of the kinds it names alone ("Any Beast or
     * Humanoid"), and those larger than it reaches ("Each Medium or smaller creature"). A kind is matched against the
     * creature's type, its stat block's tags and its stat block's name.
     *
     * @param except  kinds it leaves alone, lower case and singular
     * @param only    the only kinds it reaches; empty for every kind
     * @param largest the largest size it reaches; null for any
     */
    record Sparing(Set<String> except, Set<String> only, CreatureSize largest) {

        static final Sparing NONE = new Sparing(Set.of(), Set.of(), null);

        Sparing {
            except = Set.copyOf(except);
            only = Set.copyOf(only);
        }

        boolean spares(EncounterParticipant creature) {
            if (creature == null) {
                return false;
            }
            String kinds = kinds(creature);
            if (except.stream().anyMatch(kind -> named(kinds, kind))) {
                return true;
            }
            if (!only.isEmpty() && only.stream().noneMatch(kind -> named(kinds, kind))) {
                return true;
            }
            if (largest != null) {
                String size = CreatureStats.size(creature);
                return size != null && CreatureSize.of(size).ordinal() > largest.ordinal();
            }
            return false;
        }

        // The creature's type, tags and stat block name, as words to match kinds against
        private static String kinds(EncounterParticipant creature) {
            String type = CreatureStats.typeForSpells(creature);
            String name = creature.getMonster() != null ? creature.getMonster().getName() : null;
            return (" " + (type != null ? type : "") + " " + (name != null ? name : "") + " ")
                    .toLowerCase(Locale.ROOT);
        }

        private static boolean named(String kinds, String kind) {
            return Pattern.compile("\\b" + Pattern.quote(kind) + "(?:s|es)?\\b").matcher(kinds).find();
        }
    }

    /**
     * One of a creature's traits that reaches others by distance.
     *
     * @param name          the trait's name
     * @param moment        when it acts
     * @param feet          how far it reaches
     * @param text          what it says
     * @param effect        what one click applies; null to leave it to the DM
     * @param hostileOnly   it reaches only creatures hostile to its creature, as a devil's Fear Aura
     * @param needsCapable  it does nothing while its creature is incapacitated
     * @param sparing       the creatures it leaves alone
     */
    record Aura(String name, AreaPrompt.Moment moment, int feet, String text, AreaPrompt.AuraEffect effect,
                boolean hostileOnly, boolean needsCapable, Sparing sparing) {

        Aura {
            sparing = sparing != null ? sparing : Sparing.NONE;
        }

        Aura(String name, AreaPrompt.Moment moment, int feet, String text, AreaPrompt.AuraEffect effect,
             boolean hostileOnly, boolean needsCapable) {
            this(name, moment, feet, text, effect, hostileOnly, needsCapable, Sparing.NONE);
        }

        /**
         * Whether the trait leaves this creature alone, whatever the distance: one of a kind it names as unaffected,
         * not of the kinds it reaches alone, or larger than it reaches (D246 phase 5). A prompt never names it.
         */
        boolean spares(EncounterParticipant creature) {
            return sparing.spares(creature);
        }
    }

    /** The creature's traits that reach others by distance, in the stat block's order. */
    static List<Aura> of(EncounterParticipant participant) {
        JsonNode root = templatesJson(participant);
        if (root == null) {
            return List.of();
        }
        List<Aura> auras = new ArrayList<>();
        for (JsonNode trait : root.path("traits")) {
            auras.addAll(readAll(trait));
        }
        return auras;
    }

    // The traits of the creature's own templates (a Tasha's spirit's) or its stat block's; none in a beast form, whose
    // traits are the form's
    private static JsonNode templatesJson(EncounterParticipant participant) {
        if (WildShapeForm.of(participant).isPresent()) {
            return null;
        }
        MonsterTemplates templates = participant.getActionTemplates();
        if ((templates == null || templates.json() == null) && participant.getMonster() != null) {
            templates = participant.getMonster().getActionTemplates();
        }
        JsonNode json = templates != null ? templates.json() : null;
        if (json == null) {
            return null;
        }
        JsonNode root = json.isArray() ? json.path(0) : json;
        return root.isObject() ? root : null;
    }

    /** The trait's first aura, or empty when it reaches nobody by distance. */
    static Optional<Aura> read(JsonNode trait) {
        return readAll(trait).stream().findFirst();
    }

    // A moment the trait's text names, where
    private record Found(AreaPrompt.Moment moment, int feet, int at) {
    }

    /**
     * The trait's auras, in the order its text says them: none when it reaches nobody by distance, one for most, two
     * for a trait that acts at the start of its creature's turns and on a touch, as a balor's Fire Aura (MM p.55).
     */
    static List<Aura> readAll(JsonNode trait) {
        String name = text(trait, "name");
        String raw = text(trait, "description");
        if (name == null || raw == null) {
            return List.of();
        }
        String description = withDc(raw);
        Matcher dies = DIES.matcher(description);
        boolean deathNamed = DEATH_NAME.matcher(name).find();
        if (deathNamed || dies.find()) {
            // A burst when it dies: each creature within N feet, said after the death
            Matcher burst = BURST.matcher(description);
            int feet;
            if (burst.find(deathNamed ? 0 : dies.start())) {
                feet = Integer.parseInt(burst.group(1) != null ? burst.group(1) : burst.group(2));
            } else {
                // A death's trait that picks its creatures, as an aurak's lightning at "the closest creature within 30
                // feet" (DSotDQ p.196), still prompts the DM with those within its reach, as a reminder
                Matcher within = WITHIN.matcher(description);
                if (!deathNamed || !within.find()) {
                    return List.of();
                }
                feet = Integer.parseInt(within.group(1));
            }
            return List.of(aura(trait, name, description, description, AreaPrompt.Moment.DEATH, feet, true));
        }
        List<Found> found = new ArrayList<>();
        first(TOUCHES, description).ifPresent(m -> found.add(new Found(AreaPrompt.Moment.HIT,
                m.group(1) != null ? Integer.parseInt(m.group(1)) : 5, m.start())));
        first(STARTS_WITHIN, description).ifPresent(m -> found.add(new Found(AreaPrompt.Moment.START_OF_TURN,
                Integer.parseInt(m.group(1)), m.start())));
        first(OWN_TURN_START, description).ifPresent(m -> found.add(new Found(AreaPrompt.Moment.SOURCE_TURN_START,
                Integer.parseInt(m.group(1)), m.start())));
        first(ENDS_WITHIN, description).ifPresent(m -> found.add(new Found(AreaPrompt.Moment.END_OF_TURN,
                Integer.parseInt(m.group(1)), m.start())));
        if (found.isEmpty()) {
            return List.of();
        }
        found.sort(Comparator.comparingInt(Found::at));
        if (found.size() == 1) {
            Found only = found.getFirst();
            return List.of(aura(trait, name, description, description, only.moment(), only.feet(), true));
        }
        // Each moment is read from its own sentences, up to the next moment's: the data's numbers belong to the trait
        // as a whole, so only the text counts
        List<Aura> auras = new ArrayList<>();
        for (int i = 0; i < found.size(); i++) {
            int from = sentenceStart(description, found.get(i).at());
            int to = i + 1 < found.size() ? sentenceStart(description, found.get(i + 1).at()) : description.length();
            String part = description.substring(from, Math.max(from, to)).trim();
            auras.add(aura(trait, name, description, part, found.get(i).moment(), found.get(i).feet(), false));
        }
        return auras;
    }

    private static Aura aura(JsonNode trait, String name, String description, String part, AreaPrompt.Moment moment,
                             int feet, boolean useData) {
        return new Aura(name, moment, feet, description, effect(useData ? trait : null, part, moment),
                HOSTILE.matcher(part).find(), NEEDS_CAPABLE.matcher(description).find(), sparing(part));
    }

    private static Optional<Matcher> first(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? Optional.of(matcher) : Optional.empty();
    }

    private static int sentenceStart(String text, int at) {
        int stop = text.lastIndexOf(". ", Math.max(0, at - 1));
        return stop < 0 ? 0 : stop + 2;
    }

    /**
     * The trait's text with its save DCs written as the book prints them: the data keeps 5etools' {@code {@dc 11}} as a
     * bare number ("must make a 11 Dexterity saving throw"), which reads "a DC 11 Dexterity saving throw" here.
     */
    static String withDc(String description) {
        return BARE_DC.matcher(description).replaceAll("a DC $1 $2 $3");
    }

    // The creatures the trait's text leaves alone or reaches alone
    private static Sparing sparing(String text) {
        Set<String> except = new LinkedHashSet<>();
        for (Pattern pattern : List.of(OTHER_THAN, NON, ISNT_A, UNLESS_IS, IMMUNE_KINDS)) {
            Matcher matcher = pattern.matcher(text);
            while (matcher.find()) {
                for (int group = 1; group <= matcher.groupCount(); group++) {
                    addKind(except, matcher.group(group));
                }
            }
        }
        Set<String> only = new LinkedHashSet<>();
        Matcher onlyMatcher = ONLY.matcher(text);
        if (onlyMatcher.find()) {
            addKind(only, onlyMatcher.group(1));
            addKind(only, onlyMatcher.group(2));
        }
        Matcher largest = LARGEST.matcher(text);
        CreatureSize size = largest.find() ? CreatureSize.of(largest.group(1)) : null;
        return except.isEmpty() && only.isEmpty() && size == null ? Sparing.NONE : new Sparing(except, only, size);
    }

    // A kind, lower case and singular: "Undead", "fiends", "demons", "an ooze"
    private static void addKind(Set<String> kinds, String kind) {
        if (kind == null || kind.isBlank()) {
            return;
        }
        String word = kind.trim().toLowerCase(Locale.ROOT);
        if (word.endsWith("ies")) {
            word = word.substring(0, word.length() - 3) + "y";
        } else if (word.endsWith("s") && !word.endsWith("ss") && !word.equals("undead")) {
            word = word.substring(0, word.length() - 1);
        }
        kinds.add(word);
    }

    /*
     * What one click applies, or null to leave it to the DM (see the class's Javadoc). The data's save, damage and
     * conditions are read when the trait is one moment (data null when it is several); the text decides what a failed
     * save gives and how its conditions end.
     */
    private static AreaPrompt.AuraEffect effect(JsonNode trait, String description, AreaPrompt.Moment moment) {
        String lower = description.toLowerCase(Locale.ROOT);
        if (REMINDER.matcher(lower).find()) {
            return null;
        }
        Integer dc = trait != null && trait.path("saveDC").isInt() ? trait.path("saveDC").asInt() : null;
        String ability = trait != null ? Ability.parse(text(trait, "saveAbility")).map(Enum::name).orElse(null) : null;
        Matcher save = SAVE.matcher(description);
        Matcher against = SAVE_AGAINST.matcher(description);
        if (save.find()) {
            dc = dc != null ? dc : Integer.valueOf(save.group(1));
            ability = ability != null ? ability : Ability.parse(save.group(2)).map(Enum::name).orElse(null);
        } else if (against.find()) {
            dc = dc != null ? dc : Integer.valueOf(against.group(2));
            ability = ability != null ? ability : Ability.parse(against.group(1)).map(Enum::name).orElse(null);
        } else if (!lower.contains("saving throw") && !lower.contains(" save")) {
            // The data's save belongs to text that names one
            dc = null;
        }
        if (dc == null || ability == null) {
            dc = null;
            ability = null;
        }

        String dice = null;
        String type = null;
        if (trait != null) {
            // The first damage the data gives
            for (JsonNode part : trait.path("effects")) {
                if ("DAMAGE".equalsIgnoreCase(text(part, "effectType")) && text(part, "damageDice") != null) {
                    dice = text(part, "damageDice");
                    type = text(part, "damageType");
                    break;
                }
            }
            if (dice == null && trait.path("damageEffects").isArray() && !trait.path("damageEffects").isEmpty()) {
                dice = text(trait.path("damageEffects").get(0), "damageDice");
                type = text(trait.path("damageEffects").get(0), "damageType");
            }
        }
        Matcher damage = DAMAGE.matcher(description);
        boolean textDamage = damage.find();
        if (dice == null || type == null) {
            dice = textDamage ? damage.group(1).replace(" ", "") : null;
            type = textDamage ? damage.group(2).toLowerCase(Locale.ROOT) : null;
        }
        if (dice != null && !readable(dice)) {
            dice = null;
            type = null;
        }

        // The conditions the text gives, each sentence that gives one read for how it ends
        Set<String> conditions = new LinkedHashSet<>();
        List<String> givingSentences = new ArrayList<>();
        Matcher gate = NEEDS_CAPABLE.matcher(description);
        List<int[]> gates = new ArrayList<>();
        while (gate.find()) {
            gates.add(new int[] {gate.start(), gate.end()});
        }
        Matcher gives = GIVES.matcher(description);
        while (gives.find()) {
            int at = gives.start();
            // "unless Bel is incapacitated" says when the trait does nothing, not what it gives
            if (gates.stream().anyMatch(span -> at >= span[0] && at < span[1])) {
                continue;
            }
            String sentence = sentence(lower, gives.start());
            // With a save, what a failed save gives: said with the save or after "On a failed save", not what follows
            // later, as a gas spore's disease poisoning its creature hours on (MM p.138)
            if (dc != null && !sentence.contains("sav") && !sentence.contains("fail")) {
                continue;
            }
            conditions.add(gives.group(1).toLowerCase(Locale.ROOT));
            if (!givingSentences.contains(sentence)) {
                givingSentences.add(sentence);
            }
        }
        conditions.retainAll(CONDITIONS);
        if (!conditions.isEmpty() && dc == null && moment != AreaPrompt.Moment.START_OF_TURN) {
            // Conditions with no save to resist them, outside a plain aura, are left to the DM
            conditions.clear();
            givingSentences.clear();
        }
        if (dice == null && conditions.isEmpty()) {
            return null;
        }
        boolean halfOnSave = dc != null && (trait != null && trait.path("halfOnSave").asBoolean(false)
                || lower.contains("half as much damage") || lower.contains("half the damage"));

        AreaPrompt.AuraEffect.Ends ends = null;
        Integer rounds = null;
        String said = String.join(" ", givingSentences);
        if (UNTIL_START_NEXT.matcher(said).find()) {
            ends = AreaPrompt.AuraEffect.Ends.START_OF_NEXT_TURN;
        } else if (UNTIL_END_NEXT.matcher(said).find()) {
            ends = AreaPrompt.AuraEffect.Ends.END_OF_NEXT_TURN;
        } else if (UNTIL_END_SOURCE_NEXT.matcher(said).find()) {
            ends = AreaPrompt.AuraEffect.Ends.END_OF_SOURCE_NEXT_TURN;
        } else if (UNTIL_END_THIS.matcher(said).find()) {
            // "Until the end of the turn" is the creature's own, which only a moment of its turn gives
            if (moment != AreaPrompt.Moment.START_OF_TURN) {
                return null;
            }
            ends = AreaPrompt.AuraEffect.Ends.END_OF_THIS_TURN;
        } else if (UNTIL.matcher(said).find()) {
            // An end that isn't a turn's: "until they leave the aura", "or until the creature is farther than 30 feet"
            return null;
        }
        if (ends == null) {
            Matcher time = FOR_TIME.matcher(said);
            if (time.find()) {
                int count = "one".equals(time.group(1)) ? 1 : Integer.parseInt(time.group(1));
                rounds = count * (time.group(2).startsWith("minute") ? 10 : time.group(2).startsWith("hour") ? 600
                        : 1);
            }
        } else if (UNTIL.matcher(said.replaceFirst("until", "")).find()) {
            return null;
        }
        boolean repeats = dc != null && REPEATS.matcher(lower).find();
        boolean repeatsOnDamage = dc != null && REPEATS_ON_DAMAGE.matcher(lower).find();
        boolean endsOnDamage = ENDS_ON_DAMAGE.matcher(lower).find();
        boolean lasting = conditions.stream().anyMatch(condition -> !"prone".equals(condition));
        if (lasting && ends == null && rounds == null && !repeats && !endsOnDamage) {
            // A condition that would stay until removed: the DM decides
            return null;
        }
        if (conditions.isEmpty()) {
            ends = null;
            rounds = null;
            repeats = false;
            repeatsOnDamage = false;
            endsOnDamage = false;
        }
        return new AreaPrompt.AuraEffect(ability, dc, halfOnSave, dice, type, List.copyOf(conditions),
                ends == AreaPrompt.AuraEffect.Ends.START_OF_NEXT_TURN, ends, rounds, repeats ? Boolean.TRUE : null,
                endsOnDamage ? Boolean.TRUE : null, repeatsOnDamage ? Boolean.TRUE : null);
    }

    // The sentence round a position
    private static String sentence(String text, int at) {
        int from = sentenceStart(text, at);
        int to = text.indexOf(". ", at);
        return text.substring(from, to < 0 ? text.length() : to + 1);
    }

    private static boolean readable(String dice) {
        try {
            Dice.parse(dice);
            return true;
        } catch (RuntimeException unreadable) {
            return false;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node != null ? node.get(field) : null;
        return value != null && value.isString() && !value.asString().isBlank() ? value.asString().trim() : null;
    }
}
