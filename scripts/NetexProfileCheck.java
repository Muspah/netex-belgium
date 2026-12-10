import java.io.BufferedInputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;

/**
 * EPIP 2026 profile rules (CEN/TS 16614-4:2026) for NeTEx documents that already pass the XSD
 * (Muspah/ndov#229). Each rule names the clause it implements, as "G.." entries from
 * contrib/epip-2026-grey-rules.md in Muspah/ndov (grey-highlighted EPIP additions), "T.." for
 * tables and "S.." for sections. One streaming pass per file, plus checks at the end of the
 * document. Every rule is hard: any violation makes the exit code 1 (decision D2 on #229).
 *
 * Scope: one document at a time. Cross-file checks (external refs) are a separate tool.
 *
 * Usage: java NetexProfileCheck <file1.xml> [file2.xml ...]
 */
public class NetexProfileCheck {

    static final String NETEX = "http://www.netex.org.uk/netex";
    static final int MAX_REPORTED_PER_RULE = 20;

    /** Rule id → description (with clause). Insertion order = report order. */
    static final Map<String, String> RULES = new LinkedHashMap<>();

    static {
        rule("G18-type-of-frame", "every frame has a TypeOfFrameRef to an EPIP frame type matching the frame class (§5.4.3, Tables 127-135)");
        rule("G19-frame-classes", "only ResourceFrame, SiteFrame, ServiceFrame, TimetableFrame, ServiceCalendarFrame (and CompositeFrame) (p. 47)");
        rule("T132-composite-contents", "a CompositeFrame contains exactly the frame types its TypeOfFrame includes (Tables 132-134, p. 48)");
        rule("G20-class-in-frame", "objects only in the frame type that lists their class (p. 47, Table 140 C, Tables 126-135)");
        rule("T130-single-line", "an EU_PI_NETWORK / EU_PI_TIMETABLE frame holds data for one LINE only (Tables 130, 131 data scope)");
        rule("G04-no-extensions", "no Extensions element; extensions only via KeyValue (p. 28, §8.16)");
        rule("G05-keylist", "keyList must not carry information NeTEx can encode elsewhere: only allowlisted keys (p. 28)");
        rule("G02-status-active", "status attribute, if present, is 'active' (p. 25)");
        rule("S812-no-delta", "modification attribute is not 'delta' or 'delete': complete data sets only (§8.12)");
        rule("G07-no-version-element", "no Version element; versions only in the version attribute (p. 29)");
        rule("G06-frame-version", "every frame carries a real version attribute (not missing, not 'any') (p. 28)");
        rule("G11-frame-fromdate", "a ValidBetween on a frame has a FromDate (p. 32)");
        rule("G21-units", "DefaultSystemOfUnits, if present, is SiKilometresAndMetres (p. 50; EPIP writes it 'SiMetresAndKilometres')");
        rule("G25-vehicle-mode", "transport modes only from VehicleMode: air bus coach funicular metro rail trolleyBus tram water cableway other (p. 59, Figure 3)");
        rule("G30-type-of-place", "every StopPlace has exactly one TypeOfPlaceRef: epip:monomodal or epip:general (p. 51, p. 79, ValueSet p. 39, Table 140 E)");
        rule("T140E-stop-hierarchy", "StopPlace hierarchy of at most two levels; a monomodal StopPlace has a Quay and no child StopPlace; children sit under a general one (§6.2, Table 140 E)");
        rule("A133-boarding-quay-type", "a Quay with BoardingPositions has a QuayType (EPIAP CEN/TS 16614-6:2024 §13.3, p. 183); QuayType is otherwise optional (EPIP p. 93 Quay table, 0:1)");
        rule("G29-quay-mode", "a monomodal StopPlace's Quay types are in Table 39, compatible with each other and with its TransportMode (pp. 77-78)");
        rule("G13-no-parent-ref", "an inline child does not carry the reference to its parent (p. 39)");
        rule("G23-point-location", "a ScheduledStopPoint/RoutePoint/TimingPoint has a Location (p. 54)");
        rule("G44-organisation", "an Operator/Authority has ContactDetails and OrganisationType (p. 114)");
        rule("G42-no-trading-name", "no TradingName on organisations; use Brand (p. 113)");
        rule("G54-sj-pattern", "a ServiceJourney refers to its JourneyPattern (p. 150)");
        rule("G55-sj-passing-times", "a ServiceJourney has at least one TimetabledPassingTime (p. 152)");
        rule("G40-destination-display", "a DestinationDisplayRef/View only on a StopPointInJourneyPattern (or a Via, or a Quay's destinations) - not on a pattern or journey (p. 109)");
        rule("G50-onward-link", "OnwardServiceLinkRef only when several ServiceLinks join the two consecutive ScheduledStopPoints (pp. 127-128)");
        rule("G16-order", "elements with an order attribute appear in ascending order (p. 43)");
        rule("G26-partial", "a 'partial' accessibility limitation comes with a ValidityCondition Description (p. 69)");
        rule("S93-data-source", "a DataSource with an Email is given at frame level (§9.3)");
        rule("S93-responsibility-set", "a ResponsibilitySet is included (§9.3)");
    }

    static void rule(String id, String description) {
        RULES.put(id, description);
    }

    static final Set<String> FRAMES = Set.of("CompositeFrame", "ResourceFrame", "SiteFrame", "ServiceFrame",
        "TimetableFrame", "ServiceCalendarFrame", "GeneralFrame", "InfrastructureFrame", "FareFrame",
        "VehicleScheduleFrame", "DriverScheduleFrame", "SalesTransactionFrame", "MobilityServiceFrame",
        "MobilityJourneyFrame");
    static final Set<String> EPIP_FRAMES = Set.of("CompositeFrame", "ResourceFrame", "SiteFrame", "ServiceFrame",
        "TimetableFrame", "ServiceCalendarFrame");

    /** TypeOfFrame → frame element class (Tables 127-135, FrameClassRef). */
    static final Map<String, String> FRAME_CLASS = Map.of(
        "epip:EU_PI_COMMON", "ResourceFrame",
        "epip:EU_PI_METADATA", "ResourceFrame",
        "epip:EU_PI_STOP", "SiteFrame",
        "epip:EU_PI_NETWORK", "ServiceFrame",
        "epip:EU_PI_TIMETABLE", "TimetableFrame",
        "epip:EU_PI_CALENDAR", "ServiceCalendarFrame",
        "epip:EU_PI_LINE_OFFER", "CompositeFrame",
        "epip:EU_PI_NETWORK_OFFER", "CompositeFrame",
        "epip:EU_PI_STOP_OFFER", "CompositeFrame");

    /** Composite TypeOfFrame → the frame types it includes (Tables 132-134). */
    static final Map<String, Set<String>> COMPOSITE_INCLUDES = Map.of(
        "epip:EU_PI_LINE_OFFER", Set.of("epip:EU_PI_COMMON", "epip:EU_PI_STOP", "epip:EU_PI_NETWORK", "epip:EU_PI_TIMETABLE", "epip:EU_PI_CALENDAR"),
        "epip:EU_PI_NETWORK_OFFER", Set.of("epip:EU_PI_COMMON", "epip:EU_PI_STOP", "epip:EU_PI_NETWORK", "epip:EU_PI_TIMETABLE", "epip:EU_PI_CALENDAR"),
        "epip:EU_PI_STOP_OFFER", Set.of("epip:EU_PI_COMMON", "epip:EU_PI_STOP"));

    /**
     * Classes placed directly in a frame of each type: the entries without an arrow in Tables
     * 127-135 (arrowed entries are nested inside another object).
     */
    static final Map<String, Set<String>> FRAME_MEMBERS = Map.of(
        "epip:EU_PI_COMMON", Set.of("ResponsibilitySet", "Operator", "Authority", "TypeOfFrame", "Branding", "DataSource", "ValueSet", "VehicleType"),
        "epip:EU_PI_METADATA", Set.of("ResponsibilitySet", "TypeOfFrame", "ValueSet"),
        "epip:EU_PI_STOP", Set.of("StopPlace", "TopographicPlace", "PointOfInterest", "GroupOfStopPlaces"),
        "epip:EU_PI_NETWORK", Set.of("Line", "FlexibleLine", "Direction", "GroupOfLines", "Network", "TariffZone",
            "DestinationDisplay", "RoutePoint", "RouteLink", "Route", "ScheduledStopPoint", "ServiceLink", "Connection",
            "SiteConnection", "DefaultConnection", "ServiceJourneyPattern", "ServicePattern", "PassengerStopAssignment",
            "DynamicStopAssignment"),
        "epip:EU_PI_TIMETABLE", Set.of("GroupOfServices", "ServiceJourney", "TemplateServiceJourney", "JourneyPartCouple",
            "ServiceJourneyInterchange", "VehicleType", "Train"),
        "epip:EU_PI_CALENDAR", Set.of("ServiceCalendar"));

    /** Allowed in any frame (Table 126), plus Codespace (framework, §8.5). */
    static final Set<String> ANY_FRAME_MEMBERS = Set.of("ValidityCondition", "ValidBetween", "AlternativeText", "KeyValue", "Codespace");

    /** VehicleMode (p. 59, Figure 3). Not an enumeration in NeTEx v2.0 any more, so listed here. */
    static final Set<String> VEHICLE_MODES = Set.of("air", "bus", "coach", "funicular", "metro", "rail", "trolleyBus",
        "tram", "water", "cableway", "other");

    /** Table 39: Quay type → compatible other Quay types, and possible transport modes. */
    record QuayCompat(Set<String> others, Set<String> modes) {}
    static final Map<String, QuayCompat> TABLE_39 = Map.of(
        "railPlatform", new QuayCompat(Set.of(), Set.of("rail", "intercityRail", "urbanRail")),
        "metroPlatform", new QuayCompat(Set.of(), Set.of("metro", "funicular")),
        "tramPlatform", new QuayCompat(Set.of("tramStop"), Set.of("tram")),
        "tramStop", new QuayCompat(Set.of("tramPlatform"), Set.of("tram")),
        "busStop", new QuayCompat(Set.of("busBay"), Set.of("bus", "coach", "trolleyBus")),
        "busBay", new QuayCompat(Set.of("busStop"), Set.of("bus", "coach", "trolleyBus")),
        "boatQuay", new QuayCompat(Set.of("ferryLanding"), Set.of("water")),
        "ferryLanding", new QuayCompat(Set.of("boatQuay"), Set.of("water")),
        "telecabinePlatform", new QuayCompat(Set.of(), Set.of("cableway")),
        "airlineGate", new QuayCompat(Set.of(), Set.of("air")));

    /** §8.16: the one key EPIP itself defines. Every other key needs a reason to be added here. */
    static final Set<String> ALLOWED_KEYS = Set.of("epip:conformance");

    /** Elements whose text content some rule reads. */
    static final Set<String> TEXT = Set.of("TransportMode", "OtherTransportModes", "QuayType", "Key",
        "DefaultSystemOfUnits", "WheelchairAccess", "StepFreeAccess", "EscalatorFreeAccess", "LiftFreeAccess",
        "AudibleSignalsAvailable", "VisualSignsAvailable", "MobilityImpairedAccess");

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: java NetexProfileCheck <file1.xml> [file2.xml ...]");
            System.exit(2);
        }
        boolean anyFailed = false;
        for (String file : args) {
            System.out.println("== Checking " + file + " ==");
            Doc doc = new Doc(file);
            doc.run();
            long total = 0;
            for (Map.Entry<String, String> r : RULES.entrySet()) {
                long n = doc.counts.getOrDefault(r.getKey(), 0L);
                total += n;
                System.out.printf("  %-24s %9d  %s%n", r.getKey(), n, r.getValue());
            }
            System.out.printf("%s: %d profile violations%n", file, total);
            anyFailed |= total > 0;
        }
        System.exit(anyFailed ? 1 : 0);
    }

    // ------------------------------------------------------------------ document state

    static final class Node {
        final String local;
        final boolean netex;
        final String id;
        final Map<String, String> attrs;
        final Set<String> children = new HashSet<>();
        StringBuilder text;
        long lastOrder = Long.MIN_VALUE;
        Frame frame;          // set when this node is a frame
        StopPlaceInfo stop;   // set when this node is a StopPlace
        Pattern pattern;      // set when this node is a journey pattern
        boolean partial;      // AccessibilityAssessment: saw a 'partial' limitation
        boolean conditionDescription; // AccessibilityAssessment: saw ValidityCondition/Description

        Node(String local, boolean netex, String id, Map<String, String> attrs) {
            this.local = local;
            this.netex = netex;
            this.id = id;
            this.attrs = attrs;
        }
    }

    static final class Frame {
        final Node node;
        final int depth;
        String type;
        final List<String> childFrameTypes = new ArrayList<>();
        final List<String> members = new ArrayList<>();   // "Class id" of frame members, checked at frame end
        int lines;
        final Set<String> journeyPatternRefs = new HashSet<>();
        final Set<String> journeyLineRefs = new HashSet<>();

        Frame(Node node, int depth) {
            this.node = node;
            this.depth = depth;
        }
    }

    static final class StopPlaceInfo {
        final String id;
        String context;
        final Set<String> placeTypes = new HashSet<>();
        String transportMode;
        String parentRef;
        final List<String> quayTypes = new ArrayList<>();
        int quays;

        StopPlaceInfo(String id) {
            this.id = id;
        }
    }

    static final class Pattern {
        final List<long[]> order = new ArrayList<>();   // [order, index]
        final List<String> stops = new ArrayList<>();
        final List<Boolean> onward = new ArrayList<>();
        final List<String> pointIds = new ArrayList<>();
        String lineRef;
        String routeRef;
    }

    static final class Doc {
        final String file;
        final ArrayList<Node> stack = new ArrayList<>();
        final Map<String, Long> counts = new HashMap<>();
        final List<Frame> frames = new ArrayList<>();

        final Map<String, StopPlaceInfo> stopPlaces = new HashMap<>();
        final Map<String, Integer> linksPerHop = new HashMap<>();
        final Map<String, Long> onwardPerHop = new HashMap<>();
        final Map<String, String> onwardExample = new HashMap<>();
        final Map<String, String> patternLine = new HashMap<>();
        final Map<String, String> patternRoute = new HashMap<>();
        final Map<String, String> routeLine = new HashMap<>();
        final Map<String, Boolean> dataSourceHasEmail = new HashMap<>();
        final List<String> frameDataSourceRefs = new ArrayList<>();
        int responsibilitySets;
        int topFrames;

        Doc(String file) {
            this.file = file;
        }

        void violation(String rule, String message) {
            if (!RULES.containsKey(rule)) {
                throw new IllegalStateException("unknown rule " + rule);
            }
            long n = counts.merge(rule, 1L, Long::sum);
            if (n <= MAX_REPORTED_PER_RULE) {
                System.out.printf("%s: [error] %s: %s%n", file, rule, message);
            } else if (n == MAX_REPORTED_PER_RULE + 1) {
                System.out.printf("%s: [error] %s: further violations counted, not printed%n", file, rule);
            }
        }

        String context(Node n) {
            StringBuilder sb = new StringBuilder(n.local);
            if (n.id != null) {
                sb.append("[@id='").append(n.id).append("']");
            }
            for (int i = stack.size() - 1; i >= 0; i--) {
                Node a = stack.get(i);
                if (a != n && a.id != null) {
                    sb.append(" in ").append(a.local).append("[@id='").append(a.id).append("']");
                    break;
                }
            }
            return sb.toString();
        }

        /** Ancestor of the top of the stack: 1 = parent, 2 = grandparent, ... */
        Node parent(int up) {
            int i = stack.size() - 1 - up;
            return i >= 0 ? stack.get(i) : null;
        }

        Frame currentFrame() {
            for (int i = stack.size() - 1; i >= 0; i--) {
                if (stack.get(i).frame != null) {
                    return stack.get(i).frame;
                }
            }
            return null;
        }

        Node nearest(String local) {
            for (int i = stack.size() - 1; i >= 0; i--) {
                if (stack.get(i).local.equals(local)) {
                    return stack.get(i);
                }
            }
            return null;
        }

        void run() throws Exception {
            XMLInputFactory f = XMLInputFactory.newInstance();
            f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            try (InputStream in = new BufferedInputStream(new FileInputStream(file), 1 << 20)) {
                XMLStreamReader r = f.createXMLStreamReader(in);
                while (r.hasNext()) {
                    switch (r.next()) {
                        case XMLStreamConstants.START_ELEMENT -> start(r);
                        case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE -> {
                            Node top = stack.getLast();
                            if (top.text != null) {
                                top.text.append(r.getTextCharacters(), r.getTextStart(), r.getTextLength());
                            }
                        }
                        case XMLStreamConstants.END_ELEMENT -> end();
                        default -> { }
                    }
                }
                r.close();
            }
            finish();
        }

        void start(XMLStreamReader r) {
            boolean netex = NETEX.equals(r.getNamespaceURI());
            String local = r.getLocalName();
            Map<String, String> attrs = new HashMap<>(4);
            for (int i = 0; i < r.getAttributeCount(); i++) {
                String ns = r.getAttributeNamespace(i);
                if (ns == null || ns.isEmpty()) {
                    attrs.put(r.getAttributeLocalName(i), r.getAttributeValue(i));
                }
            }
            Node node = new Node(local, netex, attrs.get("id"), attrs);
            Node parent = stack.isEmpty() ? null : stack.getLast();
            if (parent != null) {
                parent.children.add(local);
            }
            stack.add(node);
            if (!netex) {
                return;
            }
            if (TEXT.contains(local)) {
                node.text = new StringBuilder();
            }

            String status = attrs.get("status");
            if (status != null && !status.equals("active")) {
                violation("G02-status-active", "status='" + status + "' on " + context(node));
            }
            String modification = attrs.get("modification");
            if ("delta".equals(modification) || "delete".equals(modification)) {
                violation("S812-no-delta", "modification='" + modification + "' on " + context(node));
            }
            String order = attrs.get("order");
            if (order != null && parent != null) {
                long o = Long.parseLong(order.strip());
                if (o < parent.lastOrder) {
                    violation("G16-order", "order " + o + " after " + parent.lastOrder + " on " + context(node));
                }
                parent.lastOrder = o;
            }

            switch (local) {
                case "Extensions" -> violation("G04-no-extensions", context(node));
                case "Version" -> violation("G07-no-version-element", context(node));
                case "TradingName" -> violation("G42-no-trading-name", context(node));
                default -> { }
            }

            if (FRAMES.contains(local)) {
                startFrame(node, parent);
                return;
            }

            Frame frame = currentFrame();
            if (frame != null && node.id != null) {
                int rel = stack.size() - 1 - frame.depth;
                // frame/X or frame/container/X: a frame member (frame headers carry no id)
                if (rel == 1 || (rel == 2 && parent.id == null)) {
                    frame.members.add(local + " " + node.id);
                    if (local.equals("Line") || local.equals("FlexibleLine")) {
                        frame.lines++;
                    }
                }
            }

            switch (local) {
                case "StopPlace" -> {
                    node.stop = new StopPlaceInfo(node.id);
                    node.stop.context = context(node);
                }
                case "Quay" -> {
                    Node sp = parent(2); // StopPlace/quays/Quay
                    if (parent != null && parent.local.equals("quays") && sp != null && sp.stop != null) {
                        sp.stop.quays++;
                    }
                }
                case "ServiceJourneyPattern", "JourneyPattern", "ServicePattern" -> node.pattern = new Pattern();
                case "ResponsibilitySet" -> responsibilitySets++;
                case "DefaultDataSourceRef" -> frameDataSourceRefs.add(attrs.get("ref"));
                case "TypeOfFrameRef" -> {
                    if (parent != null && parent.frame != null) {
                        parent.frame.type = attrs.get("ref");
                    }
                }
                case "TypeOfPlaceRef" -> {
                    Node sp = parent(2); // StopPlace/placeTypes/TypeOfPlaceRef
                    if (parent != null && parent.local.equals("placeTypes") && sp != null && sp.stop != null) {
                        sp.stop.placeTypes.add(attrs.get("ref"));
                    }
                }
                case "ParentSiteRef", "ParentZoneRef", "SiteRef" -> {
                    if (parent != null && parent.local.equals("Quay") && parent(2) != null && "quays".equals(parent(2).local)) {
                        violation("G13-no-parent-ref", local + " on inline " + context(parent));
                    }
                    if (local.equals("ParentSiteRef") && parent != null && parent.stop != null) {
                        parent.stop.parentRef = attrs.get("ref");
                    }
                }
                case "JourneyRef", "VehicleJourneyRef", "ServiceJourneyRef" -> {
                    if (parent != null && parent.local.equals("TimetabledPassingTime")) {
                        violation("G13-no-parent-ref", local + " on inline " + context(parent));
                    }
                }
                case "ScheduledStopPointRef" -> {
                    if (parent != null && parent.local.equals("StopPointInJourneyPattern")) {
                        Node pat = parent(3); // pattern/pointsInSequence/StopPointInJourneyPattern/ScheduledStopPointRef
                        if (pat != null && pat.pattern != null) {
                            pat.pattern.stops.set(pat.pattern.stops.size() - 1, attrs.get("ref"));
                        }
                    }
                }
                case "StopPointInJourneyPattern" -> {
                    Node pat = parent(2); // pattern/pointsInSequence/StopPointInJourneyPattern
                    if (pat != null && pat.pattern != null) {
                        Pattern p = pat.pattern;
                        p.order.add(new long[] {order == null ? p.stops.size() : Long.parseLong(order.strip()), p.stops.size()});
                        p.stops.add(null);
                        p.onward.add(false);
                        p.pointIds.add(node.id);
                    }
                }
                case "DestinationDisplayRef", "DestinationDisplayView" -> {
                    if (parent != null && !Set.of("StopPointInJourneyPattern", "Via", "destinations").contains(parent.local)) {
                        violation("G40-destination-display", local + " on " + context(parent));
                    }
                }
                case "OnwardServiceLinkRef" -> {
                    Node pat = parent(3);
                    if (parent != null && parent.local.equals("StopPointInJourneyPattern") && pat != null && pat.pattern != null) {
                        pat.pattern.onward.set(pat.pattern.onward.size() - 1, true);
                    }
                }
                case "LineRef" -> {
                    // JourneyPattern RouteView/LineRef, ServiceJourney LineRef, Route LineRef
                    Node owner = parent != null && parent.local.equals("RouteView") ? parent(2) : parent;
                    if (owner != null && owner.pattern != null) {
                        owner.pattern.lineRef = attrs.get("ref");
                    } else if (owner != null && owner.local.equals("Route") && owner.id != null) {
                        routeLine.put(owner.id, attrs.get("ref"));
                    } else if (owner != null && owner.local.equals("ServiceJourney") && frame != null) {
                        frame.journeyLineRefs.add(attrs.get("ref"));
                    }
                }
                case "RouteRef" -> {
                    if (parent != null && parent.pattern != null) {
                        parent.pattern.routeRef = attrs.get("ref");
                    }
                }
                case "ServiceJourneyPatternRef", "JourneyPatternRef" -> {
                    if (parent != null && parent.local.equals("ServiceJourney") && frame != null) {
                        frame.journeyPatternRefs.add(attrs.get("ref"));
                    }
                }
                default -> { }
            }
        }

        void startFrame(Node node, Node parent) {
            if (!EPIP_FRAMES.contains(node.local)) {
                violation("G19-frame-classes", context(node));
            }
            String version = node.attrs.get("version");
            if (version == null || version.isBlank() || version.equals("any")) {
                violation("G06-frame-version", "version=" + (version == null ? "missing" : "'" + version + "'") + " on " + context(node));
            }
            String ds = node.attrs.get("dataSourceRef");
            if (ds != null) {
                frameDataSourceRefs.add(ds);
            }
            node.frame = new Frame(node, stack.size() - 1);
            frames.add(node.frame);
            Frame outer = null;
            for (int i = stack.size() - 2; i >= 0; i--) {
                if (stack.get(i).frame != null) {
                    outer = stack.get(i).frame;
                    break;
                }
            }
            if (outer == null) {
                topFrames++;
            }
        }

        void end() {
            Node node = stack.removeLast();
            Node parent = stack.isEmpty() ? null : stack.getLast();
            if (!node.netex) {
                return;
            }
            String text = node.text == null ? null : node.text.toString().strip();

            if (node.frame != null) {
                endFrame(node);
                return;
            }

            switch (node.local) {
                case "TransportMode", "OtherTransportModes" -> {
                    for (String mode : text.split("\\s+")) {
                        if (!mode.isEmpty() && !VEHICLE_MODES.contains(mode)) {
                            violation("G25-vehicle-mode", node.local + "='" + mode + "' in " + context(node));
                        }
                    }
                    if (node.local.equals("TransportMode") && parent != null && parent.stop != null) {
                        parent.stop.transportMode = text;
                    }
                }
                case "QuayType" -> {
                    Node quay = parent;
                    Node sp = quay == null ? null : nearest("StopPlace");
                    if (sp != null && sp.stop != null) {
                        sp.stop.quayTypes.add(text);
                    }
                }
                case "Key" -> {
                    if (!ALLOWED_KEYS.contains(text)) {
                        violation("G05-keylist", "key '" + text + "' in " + context(parent == null ? node : parent));
                    }
                }
                case "DefaultSystemOfUnits" -> {
                    if (!text.equals("SiKilometresAndMetres")) {
                        violation("G21-units", "'" + text + "' in " + context(node));
                    }
                }
                case "WheelchairAccess", "StepFreeAccess", "EscalatorFreeAccess", "LiftFreeAccess",
                     "AudibleSignalsAvailable", "VisualSignsAvailable", "MobilityImpairedAccess" -> {
                    if ("partial".equals(text)) {
                        Node aa = nearest("AccessibilityAssessment");
                        if (aa != null) {
                            aa.partial = true;
                        }
                    }
                }
                case "Description" -> {
                    if (parent != null && parent.local.endsWith("ValidityCondition")) {
                        Node aa = nearest("AccessibilityAssessment");
                        if (aa != null) {
                            aa.conditionDescription = true;
                        }
                    }
                }
                case "AccessibilityAssessment" -> {
                    if (node.partial && !node.conditionDescription) {
                        violation("G26-partial", context(node));
                    }
                }
                case "ValidBetween" -> {
                    Node owner = parent != null && parent.local.equals("validityConditions") ? stack.size() >= 2 ? stack.get(stack.size() - 2) : null : parent;
                    if (owner != null && owner.frame != null && !node.children.contains("FromDate")) {
                        violation("G11-frame-fromdate", "ValidBetween without FromDate on " + context(owner));
                    }
                }
                case "ScheduledStopPoint", "RoutePoint", "TimingPoint" -> {
                    if (!node.children.contains("Location")) {
                        violation("G23-point-location", context(node));
                    }
                }
                case "Operator", "Authority" -> {
                    if (node.id != null && (!node.children.contains("ContactDetails") || !node.children.contains("OrganisationType"))) {
                        violation("G44-organisation", (node.children.contains("ContactDetails") ? "" : "no ContactDetails ")
                            + (node.children.contains("OrganisationType") ? "" : "no OrganisationType ") + "on " + context(node));
                    }
                }
                case "DataSource" -> {
                    if (node.id != null) {
                        dataSourceHasEmail.put(node.id, node.children.contains("Email"));
                    }
                }
                case "ServiceJourney" -> {
                    if (!node.children.contains("JourneyPatternRef") && !node.children.contains("ServiceJourneyPatternRef")
                        && !node.children.contains("JourneyPatternView")) {
                        violation("G54-sj-pattern", context(node));
                    }
                    if (!node.children.contains("passingTimes")) {
                        violation("G55-sj-passing-times", context(node));
                    }
                }
                case "passingTimes" -> {
                    if (parent != null && parent.local.equals("ServiceJourney") && !node.children.contains("TimetabledPassingTime")) {
                        violation("G55-sj-passing-times", "empty passingTimes in " + context(parent));
                    }
                }
                case "FromPointRef", "ToPointRef" -> {
                    if (parent != null && parent.local.equals("ServiceLink")) {
                        parent.attrs.put("_" + node.local, node.attrs.get("ref")); // read at ServiceLink end
                    }
                }
                case "ServiceLink" -> {
                    String from = node.attrs.get("_FromPointRef");
                    String to = node.attrs.get("_ToPointRef");
                    if (from != null && to != null) {
                        linksPerHop.merge(from + '\u0001' + to, 1, Integer::sum);
                    }
                }
                case "Quay" -> {
                    if (node.children.contains("boardingPositions") && !node.children.contains("QuayType")) {
                        violation("A133-boarding-quay-type", "Quay with BoardingPositions but no QuayType: " + context(node));
                    }
                }
                case "StopPlace" -> {
                    if (node.stop != null && node.id != null) {
                        stopPlaces.put(node.id, node.stop);
                    }
                }
                default -> { }
            }

            if (node.pattern != null) {
                endPattern(node);
            }
        }

        void endPattern(Node node) {
            Pattern p = node.pattern;
            if (node.id != null) {
                if (p.lineRef != null) {
                    patternLine.put(node.id, p.lineRef);
                }
                if (p.routeRef != null) {
                    patternRoute.put(node.id, p.routeRef);
                }
            }
            List<long[]> seq = new ArrayList<>(p.order);
            seq.sort((a, b) -> Long.compare(a[0], b[0]));
            for (int i = 0; i + 1 < seq.size(); i++) {
                int here = (int) seq.get(i)[1];
                int next = (int) seq.get(i + 1)[1];
                if (p.onward.get(here) && p.stops.get(here) != null && p.stops.get(next) != null) {
                    String hop = p.stops.get(here) + '\u0001' + p.stops.get(next);
                    onwardPerHop.merge(hop, 1L, Long::sum);
                    onwardExample.putIfAbsent(hop, "StopPointInJourneyPattern[@id='" + p.pointIds.get(here) + "']");
                }
            }
        }

        void endFrame(Node node) {
            Frame frame = node.frame;
            String type = frame.type;
            if (type == null) {
                violation("G18-type-of-frame", "no TypeOfFrameRef on " + context(node));
            } else if (!FRAME_CLASS.containsKey(type)) {
                violation("G18-type-of-frame", "unknown TypeOfFrame '" + type + "' on " + context(node));
            } else if (!FRAME_CLASS.get(type).equals(node.local)) {
                violation("G18-type-of-frame", type + " belongs on a " + FRAME_CLASS.get(type) + ", not on " + context(node));
            }
            // tell the enclosing composite which frame type it holds
            for (int i = stack.size() - 1; i >= 0; i--) {
                if (stack.get(i).frame != null) {
                    stack.get(i).frame.childFrameTypes.add(type == null ? "?" : type);
                    break;
                }
            }
            if (type != null && COMPOSITE_INCLUDES.containsKey(type)) {
                Set<String> allowed = COMPOSITE_INCLUDES.get(type);
                Set<String> present = new HashSet<>(frame.childFrameTypes);
                for (String t : present) {
                    if (!allowed.contains(t)) {
                        violation("T132-composite-contents", type + " contains a " + t + " frame: " + context(node));
                    }
                }
                for (String t : allowed) {
                    if (!present.contains(t)) {
                        violation("T132-composite-contents", type + " lacks a " + t + " frame: " + context(node));
                    }
                }
            }
            Set<String> members = type == null ? null : FRAME_MEMBERS.get(type);
            if (members != null) {
                Map<String, Long> wrong = new LinkedHashMap<>();
                for (String m : frame.members) {
                    String cls = m.substring(0, m.indexOf(' '));
                    if (!members.contains(cls) && !ANY_FRAME_MEMBERS.contains(cls)) {
                        if (wrong.merge(cls, 1L, Long::sum) == 1) {
                            violation("G20-class-in-frame", m + " in " + type + " " + context(node));
                        } else {
                            counts.merge("G20-class-in-frame", 1L, Long::sum);
                        }
                    }
                }
            }
            if ("epip:EU_PI_NETWORK".equals(type) && frame.lines > 1) {
                violation("T130-single-line", frame.lines + " Lines in " + context(node));
            }
        }

        void finish() {
            // T130 for timetable frames: lines reached via journey patterns (resolved now, any order)
            for (Frame frame : frames) {
                if (!"epip:EU_PI_TIMETABLE".equals(frame.type)) {
                    continue;
                }
                Set<String> lines = new HashSet<>(frame.journeyLineRefs);
                for (String pat : frame.journeyPatternRefs) {
                    String line = patternLine.get(pat);
                    if (line == null && patternRoute.containsKey(pat)) {
                        line = routeLine.get(patternRoute.get(pat));
                    }
                    if (line != null) {
                        lines.add(line);
                    }
                }
                if (lines.size() > 1) {
                    violation("T130-single-line", lines.size() + " Lines served by the journeys in " + frame.node.local
                        + "[@id='" + frame.node.id + "']");
                }
            }

            // G50: an OnwardServiceLinkRef on a hop with a single ServiceLink
            for (Map.Entry<String, Long> e : onwardPerHop.entrySet()) {
                if (linksPerHop.getOrDefault(e.getKey(), 0) <= 1) {
                    long n = e.getValue();
                    String[] hop = e.getKey().split("\u0001");
                    violation("G50-onward-link", n + "x on hop " + hop[0] + " -> " + hop[1] + " with "
                        + linksPerHop.getOrDefault(e.getKey(), 0) + " ServiceLink, e.g. " + onwardExample.get(e.getKey()));
                    counts.merge("G50-onward-link", n - 1, Long::sum);
                }
            }

            // Stop places: type of place, hierarchy, quay/mode compatibility
            Set<String> parents = new HashSet<>();
            for (StopPlaceInfo sp : stopPlaces.values()) {
                if (sp.parentRef != null) {
                    parents.add(sp.parentRef);
                }
            }
            for (StopPlaceInfo sp : stopPlaces.values()) {
                Set<String> epip = new HashSet<>(sp.placeTypes);
                epip.retainAll(Set.of("epip:monomodal", "epip:general"));
                if (epip.size() != 1) {
                    violation("G30-type-of-place", "placeTypes " + sp.placeTypes + " on " + sp.context);
                }
                // The rules below need the category. A wrong spelling is already a G30 violation;
                // reading the example's spelling (p. 51) as its category here keeps one mistake from
                // being counted again under T140E, and still lets T140E/G29 check the structure.
                boolean monomodal = category(sp).equals("monomodal");
                if (sp.parentRef != null) {
                    StopPlaceInfo parent = stopPlaces.get(sp.parentRef);
                    if (parent != null && parent.parentRef != null) {
                        violation("T140E-stop-hierarchy", "three levels: " + sp.id + " -> " + parent.id + " -> " + parent.parentRef);
                    }
                    if (parent != null && !category(parent).equals("general")) {
                        violation("T140E-stop-hierarchy", "parent " + parent.id + " of " + sp.id + " is not epip:general");
                    }
                }
                if (monomodal) {
                    // Counts Quay elements: QuayType is optional (0:1), a Quay without one is still a Quay (ndov#254).
                    if (sp.quays == 0) {
                        violation("T140E-stop-hierarchy", "monomodal StopPlace without Quay: " + sp.context);
                    }
                    if (parents.contains(sp.id)) {
                        violation("T140E-stop-hierarchy", "monomodal StopPlace contains another StopPlace: " + sp.context);
                    }
                    checkQuayModes(sp);
                }
            }

            if (topFrames > 0 && responsibilitySets == 0) {
                violation("S93-responsibility-set", "no ResponsibilitySet in the document");
            }
            if (topFrames > 0 && frameDataSourceRefs.isEmpty()) {
                violation("S93-data-source", "no DataSource referenced at frame level (DefaultDataSourceRef or frame dataSourceRef)");
            }
            for (String ref : frameDataSourceRefs) {
                Boolean email = dataSourceHasEmail.get(ref);
                if (email == null) {
                    violation("S93-data-source", "frame-level DataSource " + ref + " is not in the document");
                } else if (!email) {
                    violation("S93-data-source", "frame-level DataSource " + ref + " has no Email");
                }
            }
        }

        static String category(StopPlaceInfo sp) {
            for (String t : sp.placeTypes) {
                switch (t) {
                    case "epip:monomodal", "epip:monomodal_stop_place" -> { return "monomodal"; }
                    case "epip:general", "epip:general_stop_place" -> { return "general"; }
                    default -> { }
                }
            }
            return "";
        }

        void checkQuayModes(StopPlaceInfo sp) {
            Set<String> types = new HashSet<>(sp.quayTypes);
            for (String t : types) {
                QuayCompat c = TABLE_39.get(t);
                if (c == null) {
                    violation("G29-quay-mode", "QuayType '" + t + "' is not in Table 39: " + sp.context);
                    return;
                }
                for (String other : types) {
                    if (!other.equals(t) && !c.others().contains(other)) {
                        violation("G29-quay-mode", "QuayTypes " + types + " are not compatible: " + sp.context);
                        return;
                    }
                }
                if (sp.transportMode != null && !c.modes().contains(sp.transportMode)) {
                    violation("G29-quay-mode", "QuayType '" + t + "' does not fit TransportMode '" + sp.transportMode + "': " + sp.context);
                    return;
                }
            }
        }
    }
}
