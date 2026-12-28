package com.tabletophelper.encounter.internal;

import com.tabletophelper.encounter.dto.Targeting;
import com.tabletophelper.monster.MonsterTemplates;
import com.tabletophelper.rules.grid.Area;
import com.tabletophelper.rules.grid.AreaOrigin;
import com.tabletophelper.rules.grid.AreaShape;
import com.tabletophelper.rules.grid.RangeType;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A monster action's reach, range and area of effect as {@link Targeting}, read from its action template when it is
 * read (D246), so the Battle Map can show an action's range and draw its Area Template. Nothing is written back: the
 * seeded data keeps its many spellings (D193, D202-D207), and this class reads them all.
 * <ul>
 *   <li>An attack: a melee attack has REACH and the {@code reach} the data gives, or the "reach 10 ft." of its
 *       text; a ranged attack DISTANCE with its normal and long range from {@code range} (a number, "80/320" or an
 *       object of normal and long), {@code rangeNormal} and {@code rangeLong}, or the "range 80/320 ft." of its text;
 *       an attack with both, as a thrown weapon, REACH with its reach and its range. A melee attack the data gives no
 *       reach keeps a null reach: none is assumed, as a swarm's is 0 feet (MM p.337).</li>
 *   <li>An area ({@code targetType} AOE_*, {@code aoeSize}): AOE_RADIUS is a SPHERE, and AOE_SQUARE a CUBE of that
 *       side (a square on the ground, as a lair's mud, drawn as the cube's footprint). Its description or DM note,
 *       when the data has one, gives the size, a line's width and a cylinder's height, and corrects the shape and
 *       size where they disagree. A cone or line starts at the monster (SELF); another shape is centred on a point
 *       within the range the text gives (POINT, DISTANCE), on a point the monster can see (SIGHT) or in its lair
 *       (SPECIAL), or on the monster itself (SELF, as "each creature within 10 feet of the dragon"). An attack's area
 *       surrounds its target (POINT, within the attack's reach or range). Without text an area is SELF, except a
 *       cylinder or a square, which are POINT with a SPECIAL range. A hand-built area with neither description nor DM
 *       note carries its stat block's words as {@code areaText} (generate_monster_actions.py), read as its text, so a
 *       sphere "centered on a point it can see within 120 feet" is placed there. A saving throw action without a
 *       targetType has the area its text names, if any.</li>
 *   <li>The creature types the action alone affects ({@code targetTypes}) or has no effect on
 *       ({@code exemptTypes}).</li>
 * </ul>
 * Pure and without Spring; the patterns are compiled once.
 */
public final class MonsterTargeting {

    /** Feet in a mile. */
    static final int MILE = 5280;

    // "range 80/320 ft.", "ranged 20/60 ft.", "range 120 feet", "range 300 ft./600 ft.", "range 30/120, one target"
    private static final Pattern RANGE_TEXT = Pattern.compile(
            "\\branged? (\\d+)(?:\\s*(?:ft\\.?|feet))?(?:\\s*/\\s*(\\d+))?");
    // "reach 10 ft.", "reach 5ft."
    private static final Pattern REACH_TEXT = Pattern.compile("\\breach (\\d+)\\s*(?:ft|feet)\\b");
    // A ranged attack's "reach 60/240 ft.", a misprint for its range
    private static final Pattern REACH_AS_RANGE = Pattern.compile("\\breach (\\d+)\\s*/\\s*(\\d+)");
    // A range written "20/60" or "120"
    private static final Pattern RANGE_FIELD = Pattern.compile("^\\s*(\\d+)\\s*(?:ft\\.?|feet)?\\s*(?:/\\s*(\\d+))?");

    // "a 20-foot-radius, 40-foot-high cylinder", "a 5-foot-radius, 20-foot-deep pit"
    private static final Pattern CYLINDER_RADIUS_FIRST = Pattern.compile(
            "(\\d+)-foot[- ]radius,? (\\d+)-foot[- ](?:high|tall|deep)\\b");
    // "a 40-foot-high, 20-foot-radius cylinder", "a 20-foot-high, 5-foot-radius geyser"
    private static final Pattern CYLINDER_HEIGHT_FIRST = Pattern.compile(
            "(\\d+)-foot[- ](?:high|tall|deep),? (\\d+)-foot[- ]radius\\b");
    // "a 60-foot cone", "a 60- foot cone"
    private static final Pattern CONE = Pattern.compile("(\\d+)-\\s?foot cone\\b");
    // "a 60-foot line that is 5 feet wide", "a 60-foot-long line"
    private static final Pattern LINE = Pattern.compile(
            "(\\d+)-foot(?:-long)? line\\b(?:[^.]{0,30}?\\bthat is (\\d+) feet wide)?");
    // "a line 100 feet long and 5 feet wide", "a line of lightning that is 20 feet long and 5 feet wide"
    private static final Pattern LINE_LONG_WIDE = Pattern.compile(
            "\\bline\\b[^.]{0,30}?\\b(\\d+) feet long and (\\d+) feet wide");
    // "a 5-foot-wide, 30-foot line"
    private static final Pattern LINE_WIDE_FIRST = Pattern.compile("(\\d+)-foot-wide,? (\\d+)-foot line\\b");
    // "a 5-foot-wide line", its length the data's
    private static final Pattern LINE_WIDE = Pattern.compile("(\\d+)-foot-wide line\\b");
    // "a 20-foot cube", "ten 10-foot cubes"
    private static final Pattern CUBE = Pattern.compile("(\\d+)-foot cubes?\\b");
    // "a 10-foot-square area", "a 20-foot square"
    private static final Pattern SQUARE = Pattern.compile("(\\d+)-foot[- ]square\\b");
    // "a 20-foot-radius sphere", "a 20-foot radius"
    private static final Pattern RADIUS = Pattern.compile("(\\d+)-foot[- ]radius\\b");
    // "each creature within 10 feet of the dragon", "all other creatures within 30 feet of her": an emanation
    private static final Pattern EMANATION = Pattern.compile(
            "\\b(?:each|all|every|any)\\b[^.]{0,80}?\\bwithin (\\d+) feet of (it|itself|him|himself|her|herself|them|"
                    + "the [a-z'-]+|[a-z'-]+)\\b");
    // What an emanation's "within N feet of ..." names that isn't the monster
    private static final Pattern NOT_THE_MONSTER = Pattern.compile(
            "\\b(?:a|an|its|that|this|each|one|another|point|target|location|object|hammer|water|mephit|area|"
                    + "creature)\\b");

    // A point within a distance: "centered on a point it can see within 120 feet of it", "within 1 mile of herself"
    private static final Pattern POINT_WITHIN = Pattern.compile(
            "(?<!hit )\\bpoints?\\b[^.]*?\\bwithin (\\d+) (feet|foot|miles?)\\b");
    // An area placed within a distance: "fills a 20-foot cube it can see within 120 feet of itself", "a 40-foot-radius
    // sphere within 120 feet of Imix"
    private static final Pattern AREA_WITHIN = Pattern.compile(
            "\\b(?:cubes?|square|sphere|area|radius|cylinder|circle)\\b[^.]*?\\bwithin (\\d+) (feet|foot|miles?)\\b");
    // A point with no distance, or a place in the lair
    private static final Pattern POINT = Pattern.compile("(?<!hit )\\bpoints?\\b");
    private static final Pattern LAIR = Pattern.compile("\\b(?:in|within) (?:the|its|his|her) lair\\b");
    // An area placed where the monster can see: "in a 20-foot square that he can see"
    private static final Pattern AREA_SEEN = Pattern.compile(
            "\\b(?:cubes?|square|sphere|area|radius|cylinder|circle)\\b[^.]*?\\bcan see\\b");
    private static final Pattern CAN_SEE = Pattern.compile("\\bcan see\\b");
    // The monster as the area's origin: "centered on itself", "a 60-foot radius around the dragon", "originating from
    // the bard", "a 30-foot cube next to her", "emanate from itself"
    private static final Pattern SELF = Pattern.compile(
            "\\bcentered on (?!(?:a|an|that|this|each|one|the target|the point|the hammer|the symbol)\\b)[a-z'-]+"
                    + "|\\b(?:radius|sphere|area|circle|cube),? around\\b|\\baround (?:itself|himself|herself)\\b"
                    + "|\\boriginating from\\b|\\bnext to (?:it|itself|him|her)\\b"
                    + "|\\b(?:emanates?|extends?|bursts?)(?: out)? from (?:it|itself|him|himself|her|herself|the)\\b"
                    + "|\\bfrom (?:itself|himself|herself)\\b");
    // An area the monster breathes or gives off, which starts at it: "exhales in a 30-foot cube", "releases a spray of
    // poison in a 15-foot cube"
    private static final Pattern GIVEN_OFF = Pattern.compile(
            "\\b(?:exhal|emit|emanat|spew|vomit|breath|releas|spray|spit)[a-z]*\\b[^.]*?\\b(?:in|fills?) an? "
                    + "\\d+-foot\\b");
    // The words that name each shape: a text that names the data's shape keeps it, even where it also gives another,
    // as a cone that "leaves a 10-foot-radius, 10-foot-high cylinder of gas"
    private static final Pattern CONE_WORD = Pattern.compile("\\bcones?\\b");
    private static final Pattern LINE_WORD = Pattern.compile("\\blines?\\b");
    private static final Pattern CUBE_WORD = Pattern.compile("\\b(?:cubes?|square)\\b");
    private static final Pattern SPHERE_WORD = Pattern.compile("\\bspheres?\\b");
    private static final Pattern CYLINDER_WORD = Pattern.compile("\\bcylinders?\\b");

    private MonsterTargeting() {
    }

    /**
     * The action's reach, range, area and creature-type limits; null when the data says nothing of any of them, as for
     * a multiattack or a trait.
     *
     * @param action one action, legendary action, lair action, bonus action or reaction of a monster's action templates
     */
    public static Targeting of(JsonNode action) {
        return read(action).targeting();
    }

    /**
     * The action of that name in the templates' JSON, found as {@link MonsterTemplates#component} finds a multiattack's
     * components: in any case, the actions first, then the legendary actions, lair actions, bonus actions, reactions
     * and traits; null when there is none.
     */
    public static JsonNode actionJson(MonsterTemplates templates, String name) {
        JsonNode json = templates != null ? templates.json() : null;
        JsonNode root = json != null && json.isArray() ? json.path(0) : json;
        if (root == null || !root.isObject() || name == null) {
            return null;
        }
        String wanted = name.trim();
        for (String list : List.of("actions", "legendaryActions", "lairActions", "bonusActions", "reactions",
                "traits")) {
            for (JsonNode entry : root.path(list)) {
                JsonNode entryName = entry.get("name");
                if (entryName != null && entryName.isString() && entryName.asString().trim().equalsIgnoreCase(wanted)) {
                    return entry;
                }
            }
        }
        return null;
    }

    /**
     * The action of that name in the list a monster action's source names (ACTION, BONUS, REACTION, LEGENDARY or LAIR),
     * so a legendary "Bite" isn't read as the action's; any list as {@link #actionJson(MonsterTemplates, String)} when
     * that one has none.
     */
    public static JsonNode actionJson(MonsterTemplates templates, String source, String name) {
        String list = source == null ? null : switch (source) {
            case "ACTION" -> "actions";
            case "BONUS" -> "bonusActions";
            case "REACTION" -> "reactions";
            case "LEGENDARY" -> "legendaryActions";
            case "LAIR" -> "lairActions";
            default -> null;
        };
        JsonNode json = templates != null ? templates.json() : null;
        JsonNode root = json != null && json.isArray() ? json.path(0) : json;
        if (list != null && root != null && root.isObject() && name != null) {
            for (JsonNode entry : root.path(list)) {
                JsonNode entryName = entry.get("name");
                if (entryName != null && entryName.isString()
                        && entryName.asString().trim().equalsIgnoreCase(name.trim())) {
                    return entry;
                }
            }
        }
        return actionJson(templates, name);
    }

    // "Each creature of the dragon's choice that is within 120 feet of the dragon" (MM p.98), "Creatures of the elder
    // brain's choice within 60 feet of it" (VGM p.173): every creature the monster chooses within a distance of itself,
    // not of its target, as an Arc Lightning's "within 30 feet of the target"; not "up to three creatures of ..."
    private static final Pattern CHOSEN_WITHIN = Pattern.compile(
            "(?:\\beach creature|(?:^|[.!?:]\\s+)creatures) of (?:its|his|her|their|the [a-z' -]{1,40}?)(?:'s|')? "
                    + "choice\\b[^.]{0,60}?\\bwithin (\\d{1,3}) feet\\b(?! of (?:the |that |a |an |its |each )?(?:target|"
                    + "image|point|location|creature|ally|object|area|spot)s?\\b)");
    // A stat block entry's name without what follows it in brackets, as "Mind Blast (Recharge 5-6)"
    private static final Pattern BRACKETED = Pattern.compile("\\s*[({].*$");

    /**
     * How far "each creature of its choice" reaches round a monster for a saving throw action, as a dragon's Frightful
     * Presence, "Each creature of the dragon's choice that is within 120 feet of the dragon and aware of it" (MM p.98),
     * an elder brain's Mind Blast (VGM p.173) or a hollow dragon's Sapping Presence (D246, phase 5); null for any other
     * action, as one creature or "up to three" of its choice, or creatures near its target. The choice, and who is
     * aware of the monster, stay the DM's.
     *
     * @param action the action's template
     * @param words  the action's words in the monster's stat block, asked for only when the template has none, and
     *               giving null for none
     */
    public static Integer choiceWithinFeet(JsonNode action, java.util.function.Supplier<String> words) {
        if (action == null || !action.isObject() || !"SAVING_THROW".equals(string(action, "deliveryMethod"))) {
            return null;
        }
        String own = string(action, "description");
        String text = own != null ? own : words != null ? words.get() : null;
        if (text == null) {
            return null;
        }
        Matcher found = CHOSEN_WITHIN.matcher(text.toLowerCase(Locale.ROOT));
        return found.find() ? positive(found.group(1)) : null;
    }

    /**
     * The words of a stat block entry of that name in the lists given, each a JSON list of named entries as the monster
     * loader stores a monster's actions, legendary actions, reactions, lair actions and traits, read in that order; a
     * name matches whatever its case and what follows it in brackets, as "Mind Blast (Recharge 5-6)". Null when none
     * does.
     */
    public static String statBlockWords(tools.jackson.databind.ObjectMapper mapper, String name, String... lists) {
        if (name == null || mapper == null) {
            return null;
        }
        String wanted = BRACKETED.matcher(name.trim()).replaceFirst("").toLowerCase(Locale.ROOT);
        for (String list : lists) {
            if (list == null || !list.trim().startsWith("[")) {
                continue;
            }
            JsonNode entries;
            try {
                entries = mapper.readTree(list);
            } catch (RuntimeException unreadable) {
                continue;
            }
            for (JsonNode entry : entries) {
                String entryName = string(entry, "name");
                if (entryName != null && BRACKETED.matcher(entryName.trim()).replaceFirst("")
                        .toLowerCase(Locale.ROOT).equals(wanted)) {
                    String description = string(entry, "description");
                    if (description != null) {
                        return description;
                    }
                }
            }
        }
        return null;
    }

    /** Where an area's origin came from. */
    enum OriginBasis {
        /** The text names it. */
        TEXT,
        /** A cone or line, which always starts at the monster. */
        SHAPE,
        /** An attack's area, around its target. */
        ATTACK,
        /** Nothing says: the shape's usual origin. */
        DEFAULT
    }

    /**
     * What the reading found, for the data test's counts.
     *
     * @param targeting     the targeting, or null
     * @param shapeFromText whether the text changed the data's shape, as a sphere its text calls a cylinder
     * @param sizeFromText  whether the text gave the area's size
     * @param sizeCorrected whether that size differs from the data's aoeSize
     * @param originBasis   where the area's origin came from; null without an area
     * @param unclassified  why an AOE_* action has no area, or null
     * @param textOnly      whether the area comes from the text of a saving throw action the data gives no targetType
     */
    record Reading(Targeting targeting, boolean shapeFromText, boolean sizeFromText, boolean sizeCorrected,
                   OriginBasis originBasis, String unclassified, boolean textOnly) {

        static final Reading NONE = new Reading(null, false, false, false, null, null, false);

        static Reading without(Targeting targeting, String unclassified) {
            return new Reading(targeting, false, false, false, null, unclassified, false);
        }
    }

    // An area as the text and data give it, before its origin
    private record Shape(AreaShape shape, int size, Integer width, Integer height) {
    }

    /** The reading of one action, with what the data test counts. */
    static Reading read(JsonNode action) {
        if (action == null || !action.isObject()) {
            return Reading.NONE;
        }
        String text = text(action);
        String attackType = string(action, "attackType");
        // "M" is the data's misreading of a 5etools "{@atk m}", a melee attack
        boolean melee = attackType != null && (attackType.startsWith("MELEE") || attackType.equals("M"));
        boolean ranged = attackType != null && attackType.contains("RANGED");

        Integer reach = whole(action.get("reach"), 0);
        if (reach == null && melee) {
            reach = group(REACH_TEXT, text);
        }
        Integer normal = null;
        Integer longRange = null;
        JsonNode range = action.get("range");
        if (range != null && range.isNumber()) {
            normal = whole(range, 1);
        } else if (range != null && range.isString()) {
            Matcher m = RANGE_FIELD.matcher(range.asString());
            if (m.find()) {
                normal = positive(m.group(1));
                longRange = positive(m.group(2));
            }
        } else if (range != null && range.isObject()) {
            normal = whole(range.get("normal"), 1);
            longRange = whole(range.get("long"), 1);
        }
        if (normal == null) {
            normal = whole(action.get("rangeNormal"), 1);
        }
        if (longRange == null) {
            longRange = whole(action.get("rangeLong"), 1);
        }
        if (normal == null && ranged) {
            Matcher m = RANGE_TEXT.matcher(text);
            Matcher misprint = REACH_AS_RANGE.matcher(text);
            if (m.find()) {
                normal = positive(m.group(1));
                longRange = longRange != null ? longRange : positive(m.group(2));
            } else if (misprint.find()) {
                normal = positive(misprint.group(1));
                longRange = longRange != null ? longRange : positive(misprint.group(2));
            }
        }
        // A ranged attack's "reach 120 ft." is its range, as an asteroid spider's Web Strand's
        if (ranged && !melee && normal == null && reach != null) {
            normal = reach;
            reach = null;
        }
        if (normal == null) {
            longRange = null;
        }

        Targeting targeting = null;
        boolean attack = attackType != null || reach != null
                || "ATTACK_ROLL".equals(string(action, "deliveryMethod"));
        if (reach != null || melee) {
            targeting = Targeting.of(RangeType.REACH, normal, longRange, reach);
        } else if (normal != null || ranged) {
            targeting = Targeting.of(RangeType.DISTANCE, normal, longRange, null);
        }

        Reading reading = area(action, text, targeting, attack);
        targeting = reading.targeting();

        List<String> onlyTypes = strings(action.get("targetTypes"));
        List<String> unaffected = strings(action.get("exemptTypes"));
        if (!onlyTypes.isEmpty() || !unaffected.isEmpty()) {
            targeting = (targeting != null ? targeting : Targeting.of(RangeType.SPECIAL, null, null, null))
                    .withTypes(onlyTypes, unaffected);
        }
        return new Reading(targeting, reading.shapeFromText(), reading.sizeFromText(), reading.sizeCorrected(),
                reading.originBasis(), reading.unclassified(), reading.textOnly());
    }

    // The area of an AOE_* action, with the targeting it brings: its own range for one placed at a point, SELF for one
    // around the monster; an attack keeps its reach or range. A saving throw action the data gives no targetType has
    // the area its text names, as a behir's "line of lightning that is 20 feet long and 5 feet wide" (MM p.25)
    private static Reading area(JsonNode action, String text, Targeting attackTargeting, boolean attack) {
        String targetType = string(action, "targetType");
        boolean typed = targetType != null && targetType.startsWith("AOE_");
        boolean textOnly = false;
        AreaShape dataShape;
        Integer dataSize;
        if (typed) {
            dataShape = switch (targetType) {
                case "AOE_CONE" -> AreaShape.CONE;
                case "AOE_LINE" -> AreaShape.LINE;
                case "AOE_CUBE", "AOE_SQUARE" -> AreaShape.CUBE;
                case "AOE_SPHERE", "AOE_RADIUS" -> AreaShape.SPHERE;
                case "AOE_CYLINDER" -> AreaShape.CYLINDER;
                default -> null;
            };
            if (dataShape == null) {
                return Reading.without(attackTargeting, "unknown targetType " + targetType);
            }
            dataSize = whole(action.get("aoeSize"), 1);
        } else {
            Shape named = attack || targetType != null || !"SAVING_THROW".equals(string(action, "deliveryMethod"))
                    ? null : shapeInText(text, null);
            if (named == null) {
                return Reading.without(attackTargeting, null);
            }
            textOnly = true;
            dataShape = named.shape();
            dataSize = named.size();
        }

        Shape found = shapeInText(text, dataShape);
        Integer emanation = null;
        Matcher emanating = EMANATION.matcher(text);
        while (emanating.find()) {
            if (!NOT_THE_MONSTER.matcher(emanating.group(2)).find()) {
                emanation = positive(emanating.group(1));
                break;
            }
        }
        if (found == null && dataShape == AreaShape.SPHERE && emanation != null && !attack) {
            found = new Shape(AreaShape.SPHERE, emanation, null, null);
        }
        Shape shape;
        if (found != null) {
            shape = found;
        } else if (dataSize != null) {
            shape = new Shape(dataShape, dataSize, null, null);
        } else {
            return Reading.without(attackTargeting, "no aoeSize and no size in its text");
        }
        boolean shapeFromText = !textOnly && found != null && found.shape() != dataShape;
        boolean sizeFromText = found != null;
        boolean sizeCorrected = found != null && dataSize != null && found.size() != dataSize;

        AreaOrigin origin;
        OriginBasis basis;
        Integer pointRange = null;
        RangeType pointRangeType = RangeType.SPECIAL;
        Matcher within;
        if (attack) {
            origin = AreaOrigin.POINT;
            basis = OriginBasis.ATTACK;
        } else if (shape.shape() == AreaShape.CONE || shape.shape() == AreaShape.LINE) {
            origin = AreaOrigin.SELF;
            basis = OriginBasis.SHAPE;
        } else if ((within = POINT_WITHIN.matcher(text)).find() || (within = AREA_WITHIN.matcher(text)).find()) {
            origin = AreaOrigin.POINT;
            basis = OriginBasis.TEXT;
            pointRange = feet(within.group(1), within.group(2));
            pointRangeType = RangeType.DISTANCE;
        } else if (POINT.matcher(text).find() || LAIR.matcher(text).find()) {
            origin = AreaOrigin.POINT;
            basis = OriginBasis.TEXT;
            pointRangeType = CAN_SEE.matcher(text).find() ? RangeType.SIGHT : RangeType.SPECIAL;
        } else if (SELF.matcher(text).find() || GIVEN_OFF.matcher(text).find()) {
            origin = AreaOrigin.SELF;
            basis = OriginBasis.TEXT;
        } else if (AREA_SEEN.matcher(text).find()) {
            origin = AreaOrigin.POINT;
            basis = OriginBasis.TEXT;
            pointRangeType = RangeType.SIGHT;
        } else if (emanation != null) {
            origin = AreaOrigin.SELF;
            basis = OriginBasis.TEXT;
        } else {
            boolean placed = shape.shape() == AreaShape.CYLINDER || "AOE_SQUARE".equals(targetType);
            origin = placed ? AreaOrigin.POINT : AreaOrigin.SELF;
            basis = OriginBasis.DEFAULT;
        }

        // "a 5-foot-wide line" that gives no length takes the data's
        Integer width = shape.width();
        Matcher wide;
        if (shape.shape() == AreaShape.LINE && width == null && (wide = LINE_WIDE.matcher(text)).find()) {
            width = positive(wide.group(1));
        }
        Area area = new Area(shape.shape(), origin, shape.size(), width, shape.height());
        Targeting targeting;
        if (attackTargeting != null) {
            targeting = attackTargeting.withArea(area);
        } else if (origin == AreaOrigin.SELF) {
            targeting = Targeting.of(RangeType.SELF, null, null, null).withArea(area);
        } else {
            targeting = Targeting.of(pointRangeType, pointRange, null, null).withArea(area);
        }
        return new Reading(targeting, shapeFromText, sizeFromText, sizeCorrected, basis, null, textOnly);
    }

    // Shapes to look for in a text that doesn't describe the data's own, a cylinder before the radius it also has
    private static final List<AreaShape> OTHER_SHAPES = List.of(AreaShape.CYLINDER, AreaShape.CONE, AreaShape.LINE,
            AreaShape.CUBE, AreaShape.SPHERE);

    // The area the text describes: the data's own shape first, then any other, so that a cone whose text also
    // mentions the cylinder of gas it leaves stays a cone; a sphere's "20-foot-radius, 20-foot-high" is a cylinder,
    // and a cylinder's text that gives only its radius keeps it a cylinder
    private static Shape shapeInText(String text, AreaShape dataShape) {
        if (text.isEmpty()) {
            return null;
        }
        Shape own = dataShape == null ? null : switch (dataShape) {
            case SPHERE -> {
                Shape cylinder = shapeOf(AreaShape.CYLINDER, text);
                yield cylinder != null ? cylinder : shapeOf(AreaShape.SPHERE, text);
            }
            case CYLINDER -> {
                Shape cylinder = shapeOf(AreaShape.CYLINDER, text);
                Shape radius = cylinder == null ? shapeOf(AreaShape.SPHERE, text) : null;
                yield cylinder != null ? cylinder
                        : radius != null ? new Shape(AreaShape.CYLINDER, radius.size(), null, null) : null;
            }
            default -> shapeOf(dataShape, text);
        };
        if (own != null) {
            return own;
        }
        if (dataShape != null && (switch (dataShape) {
            case CONE -> CONE_WORD;
            case LINE -> LINE_WORD;
            case CUBE -> CUBE_WORD;
            case SPHERE -> SPHERE_WORD;
            case CYLINDER -> CYLINDER_WORD;
        }).matcher(text).find()) {
            return null;
        }
        for (AreaShape other : OTHER_SHAPES) {
            Shape shape = other != dataShape ? shapeOf(other, text) : null;
            if (shape != null) {
                return shape;
            }
        }
        return null;
    }

    private static Shape shapeOf(AreaShape shape, String text) {
        Matcher m;
        return switch (shape) {
            case CONE -> (m = CONE.matcher(text)).find() ? sized(AreaShape.CONE, m.group(1), null, null) : null;
            case CUBE -> (m = CUBE.matcher(text)).find() || (m = SQUARE.matcher(text)).find()
                    ? sized(AreaShape.CUBE, m.group(1), null, null) : null;
            case SPHERE -> (m = RADIUS.matcher(text)).find() ? sized(AreaShape.SPHERE, m.group(1), null, null) : null;
            case CYLINDER -> (m = CYLINDER_RADIUS_FIRST.matcher(text)).find()
                    ? sized(AreaShape.CYLINDER, m.group(1), null, m.group(2))
                    : (m = CYLINDER_HEIGHT_FIRST.matcher(text)).find()
                    ? sized(AreaShape.CYLINDER, m.group(2), null, m.group(1)) : null;
            case LINE -> (m = LINE.matcher(text)).find() ? sized(AreaShape.LINE, m.group(1), m.group(2), null)
                    : (m = LINE_LONG_WIDE.matcher(text)).find() ? sized(AreaShape.LINE, m.group(1), m.group(2), null)
                    : (m = LINE_WIDE_FIRST.matcher(text)).find() ? sized(AreaShape.LINE, m.group(2), m.group(1), null)
                    : null;
        };
    }

    private static Shape sized(AreaShape shape, String size, String width, String height) {
        Integer feet = positive(size);
        return feet != null ? new Shape(shape, feet, positive(width), positive(height)) : null;
    }

    // The action's description and DM note, in lower case; with neither, the stat block's words an area action carries
    // (areaText, written by generate_monster_actions.py for the hand-built areas with no text), and else its name, as a
    // lair action's text
    private static String text(JsonNode action) {
        String description = string(action, "description");
        String note = string(action, "dmNote");
        String text = description != null && note != null ? description + "\n" + note
                : description != null ? description : note;
        if (text == null) {
            text = string(action, "areaText");
        }
        if (text == null) {
            text = string(action, "name");
        }
        return text != null ? text.toLowerCase(Locale.ROOT) : "";
    }

    private static Integer feet(String number, String unit) {
        Integer n = positive(number);
        return n != null && unit.startsWith("mile") ? n * MILE : n;
    }

    private static Integer group(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        return m.find() ? positive(m.group(1)) : null;
    }

    private static String string(JsonNode node, String key) {
        JsonNode value = node.get(key);
        return value != null && value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }

    // A whole number at least the minimum, from a number or numeric text; null otherwise
    private static Integer whole(JsonNode value, int minimum) {
        if (value == null) {
            return null;
        }
        Integer n = value.isIntegralNumber() ? Integer.valueOf(value.asInt())
                : value.isString() ? positive(value.asString().trim()) : null;
        return n != null && n >= minimum ? n : null;
    }

    private static Integer positive(String digits) {
        if (digits == null || digits.isEmpty() || digits.length() > 6) {
            return null;
        }
        for (int i = 0; i < digits.length(); i++) {
            if (!Character.isDigit(digits.charAt(i))) {
                return null;
            }
        }
        int n = Integer.parseInt(digits);
        return n > 0 ? n : null;
    }

    private static List<String> strings(JsonNode value) {
        if (value == null || !value.isArray() || value.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(value.size());
        for (JsonNode entry : value) {
            if (entry.isString() && !entry.asString().isBlank()) {
                out.add(entry.asString());
            }
        }
        return out;
    }
}
