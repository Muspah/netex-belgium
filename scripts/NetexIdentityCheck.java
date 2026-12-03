import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Enforces the xsd:key / xsd:unique / xsd:keyref identity constraints of NeTEx_publication.xsd in
 * linear time (Muspah/ndov#229).
 *
 * Why: EPIP (CEN/TS 16614-4:2026 §9.2) requires validation against NeTEx_publication.xsd, which
 * is the grammar plus ~1825 identity constraints. Xerces evaluates those at roughly 4 MB/min,
 * about 27 h for the Belgian network offer. This tool reads the constraint definitions straight
 * from the pinned XSD (it does not hand-code them) and checks them in two streaming passes per
 * file: keys/uniques first, then keyrefs. Run it next to XsdValidate on
 * NeTEx_publication-NoConstraint.xsd: grammar + identity constraints = NeTEx_publication.xsd.
 *
 * Semantics followed (XML Schema 1.0, §3.11):
 * - All constraints sit on PublicationDelivery (the root); selectors are unions of .//a[/b[/c]]
 *   paths, child axis after the first step. An unprefixed step means "no namespace", so in a
 *   NeTEx document it never matches (two such steps exist in v2.0).
 * - Fields are @attr, '.' (the element's text) or a child element's text.
 * - key: every selected element must have every field, and the tuples are unique.
 * - unique: tuples are unique among the elements that have every field.
 * - keyref: every element with every field must match a tuple of the referred key/unique.
 * ponytail: values are compared as whitespace-collapsed strings, not as typed values. That is
 * exact for the id/version/ref fields (string types); for xsd:date fields (OperatingDay
 * CalendarDate) it would treat equal dates in different time-zone notations as different.
 * Add typed comparison if a document ever writes dates that way.
 *
 * Usage: java NetexIdentityCheck <NeTEx_publication.xsd> <file1.xml> [file2.xml ...]
 * Exit 1 if any file violates a constraint, 2 on usage or an unsupported constraint form.
 */
public class NetexIdentityCheck {

    static final String NETEX = "http://www.netex.org.uk/netex";
    static final String XSD = XMLConstants.W3C_XML_SCHEMA_NS_URI;
    static final int MAX_REPORTED_PER_CONSTRAINT = 20;

    enum Kind { KEY, UNIQUE, KEYREF }

    /** One step of a selector path: namespace ("" = none) and local name. */
    record Step(String ns, String local) {}

    /** A field: an attribute (no namespace), the element's own text, or a direct child's text. */
    record Field(char type, String ns, String name) {} // type: 'a' attribute, 's' self, 'c' child

    static final class Constraint {
        final Kind kind;
        final String name;
        final String refer;
        final List<Field> fields = new ArrayList<>();
        final Set<String> table = new HashSet<>();
        Constraint referred;
        long errors;
        long checked;

        Constraint(Kind kind, String name, String refer) {
            this.kind = kind;
            this.name = name;
            this.refer = refer;
        }
    }

    /** A selector path registered under its last step, so matching costs one map lookup per element. */
    record PathMatch(Constraint constraint, List<Step> steps) {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: java NetexIdentityCheck <NeTEx_publication.xsd> <file1.xml> [file2.xml ...]");
            System.exit(2);
        }
        List<Constraint> constraints = new ArrayList<>();
        Map<String, List<PathMatch>> byLastStep = loadConstraints(new File(args[0]), constraints);
        System.out.println("Loaded " + constraints.size() + " identity constraints from " + args[0]);

        boolean anyFailed = false;
        for (int i = 1; i < args.length; i++) {
            System.out.println("== Checking " + args[i] + " ==");
            for (Constraint c : constraints) {
                c.table.clear();
                c.errors = 0;
                c.checked = 0;
            }
            long t0 = System.currentTimeMillis();
            new Pass(args[i], byLastStep, false).run();
            new Pass(args[i], byLastStep, true).run();
            long errors = 0;
            long keyValues = 0;
            long refValues = 0;
            Map<String, Long> perConstraint = new TreeMap<>();
            for (Constraint c : constraints) {
                if (c.kind == Kind.KEYREF) {
                    refValues += c.checked;
                } else {
                    keyValues += c.checked;
                }
                if (c.errors > 0) {
                    perConstraint.put(c.name, c.errors);
                    errors += c.errors;
                }
            }
            perConstraint.forEach((name, n) -> System.out.println("  " + name + ": " + n));
            // The counts show the check actually matched something: 0 errors over 0 values proves nothing.
            System.out.printf("%s: %d identity-constraint errors; checked %d key/unique and %d keyref values (%d s)%n",
                args[i], errors, keyValues, refValues, (System.currentTimeMillis() - t0) / 1000);
            anyFailed |= errors > 0;
        }
        System.exit(anyFailed ? 1 : 0);
    }

    // ---------------------------------------------------------------- XSD

    static Map<String, List<PathMatch>> loadConstraints(File xsd, List<Constraint> out) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Element schema = dbf.newDocumentBuilder().parse(xsd).getDocumentElement();

        Map<String, Constraint> byName = new HashMap<>();
        Map<String, List<PathMatch>> byLastStep = new HashMap<>();
        NodeList elements = schema.getElementsByTagNameNS(XSD, "element");
        for (int i = 0; i < elements.getLength(); i++) {
            Element decl = (Element) elements.item(i);
            for (Element c = firstChildElement(decl); c != null; c = nextSiblingElement(c)) {
                if (!XSD.equals(c.getNamespaceURI())) {
                    continue;
                }
                Kind kind = switch (c.getLocalName()) {
                    case "key" -> Kind.KEY;
                    case "unique" -> Kind.UNIQUE;
                    case "keyref" -> Kind.KEYREF;
                    default -> null;
                };
                if (kind == null) {
                    continue;
                }
                if (!"PublicationDelivery".equals(decl.getAttribute("name"))) {
                    fail("identity constraint " + c.getAttribute("name") + " is on element "
                        + decl.getAttribute("name") + ", not PublicationDelivery: unsupported");
                }
                Constraint con = new Constraint(kind, c.getAttribute("name"), localPart(c.getAttribute("refer")));
                for (Element part = firstChildElement(c); part != null; part = nextSiblingElement(part)) {
                    switch (part.getLocalName()) {
                        case "selector" -> {
                            for (String path : part.getAttribute("xpath").split("\\|")) {
                                List<Step> steps = parseSelector(path.trim(), part, con.name);
                                byLastStep.computeIfAbsent(steps.getLast().local(), k -> new ArrayList<>())
                                    .add(new PathMatch(con, steps));
                            }
                        }
                        case "field" -> con.fields.add(parseField(part.getAttribute("xpath").trim(), part, con.name));
                        case "annotation" -> { }
                        default -> fail("unexpected <" + part.getLocalName() + "> in " + con.name);
                    }
                }
                if (con.fields.isEmpty()) {
                    fail(con.name + " has no fields");
                }
                if (byName.put(con.name, con) != null) {
                    fail("duplicate constraint name " + con.name);
                }
                out.add(con);
            }
        }
        for (Constraint c : out) {
            if (c.kind == Kind.KEYREF) {
                c.referred = byName.get(c.refer);
                if (c.referred == null || c.referred.kind == Kind.KEYREF) {
                    fail(c.name + " refers to " + c.refer + ", which is not a key/unique");
                }
                if (c.referred.fields.size() != c.fields.size()) {
                    fail(c.name + " has a different field count than " + c.refer);
                }
            }
        }
        if (out.isEmpty()) {
            fail("no identity constraints found in " + xsd + " (is this NeTEx_publication.xsd?)");
        }
        return byLastStep;
    }

    /** ".//p:a/p:b" → [a, b]. Anything else is rejected: better to stop than to check less. */
    static List<Step> parseSelector(String xpath, Element ctx, String constraint) {
        if (!xpath.startsWith(".//")) {
            fail("selector '" + xpath + "' in " + constraint + " does not start with .//");
        }
        List<Step> steps = new ArrayList<>();
        for (String step : xpath.substring(3).split("/")) {
            steps.add(qname(step, ctx, "selector '" + xpath + "' in " + constraint));
        }
        return steps;
    }

    static Field parseField(String xpath, Element ctx, String constraint) {
        String x = xpath;
        while (x.startsWith("./")) {
            x = x.substring(2); // "././@id" means "@id"
        }
        if (x.equals(".")) {
            return new Field('s', null, null);
        }
        if (x.startsWith("@")) {
            if (x.contains(":")) {
                fail("namespaced attribute field '" + xpath + "' in " + constraint + " is unsupported");
            }
            return new Field('a', "", x.substring(1));
        }
        Step child = qname(x, ctx, "field '" + xpath + "' in " + constraint);
        return new Field('c', child.ns(), child.local());
    }

    static Step qname(String s, Element ctx, String where) {
        if (!s.matches("([A-Za-z_][\\w.-]*:)?[A-Za-z_][\\w.-]*")) {
            fail("unsupported step '" + s + "' in " + where);
        }
        int colon = s.indexOf(':');
        if (colon < 0) {
            return new Step("", s); // XSD 1.0: an unprefixed name in an XPath means no namespace
        }
        String ns = ctx.lookupNamespaceURI(s.substring(0, colon));
        if (ns == null) {
            fail("unbound prefix in '" + s + "' in " + where);
        }
        return new Step(ns, s.substring(colon + 1));
    }

    static String localPart(String qname) {
        return qname.isEmpty() ? null : qname.substring(qname.indexOf(':') + 1);
    }

    static Element firstChildElement(Element e) {
        for (var n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element el) {
                return el;
            }
        }
        return null;
    }

    static Element nextSiblingElement(Element e) {
        for (var n = e.getNextSibling(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element el) {
                return el;
            }
        }
        return null;
    }

    static void fail(String message) {
        System.err.println("NetexIdentityCheck: " + message);
        System.exit(2);
    }

    // ---------------------------------------------------------------- document

    /** A selected element whose field values are not all known yet (text or child fields). */
    static final class Pending {
        final Constraint constraint;
        final String[] values;
        final boolean[] seen;
        final Frame frame;

        Pending(Constraint constraint, Frame frame) {
            this.constraint = constraint;
            this.values = new String[constraint.fields.size()];
            this.seen = new boolean[values.length];
            this.frame = frame;
        }
    }

    static final class Frame {
        final String ns;
        final String local;
        final String id;           // own @id, for error context
        List<Pending> pending;      // selected here, waiting for text/child fields
        StringBuilder text;         // collected only when someone needs it
        List<Pending> childOf;      // parent's pending entries that want this element's text

        Frame(String ns, String local, String id) {
            this.ns = ns;
            this.local = local;
            this.id = id;
        }
    }

    static final class Pass {
        final String file;
        final Map<String, List<PathMatch>> byLastStep;
        final boolean keyrefs;
        final ArrayList<Frame> stack = new ArrayList<>();

        Pass(String file, Map<String, List<PathMatch>> byLastStep, boolean keyrefs) {
            this.file = file;
            this.byLastStep = byLastStep;
            this.keyrefs = keyrefs;
        }

        void run() throws Exception {
            XMLInputFactory f = XMLInputFactory.newInstance();
            f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            f.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
            try (InputStream in = new BufferedInputStream(new FileInputStream(file), 1 << 20)) {
                XMLStreamReader r = f.createXMLStreamReader(in);
                while (r.hasNext()) {
                    switch (r.next()) {
                        case XMLStreamConstants.START_ELEMENT -> start(r);
                        case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE -> {
                            Frame top = stack.getLast();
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
        }

        void start(XMLStreamReader r) {
            String ns = r.getNamespaceURI() == null ? "" : r.getNamespaceURI();
            String local = r.getLocalName();
            Frame frame = new Frame(ns, local, r.getAttributeValue(null, "id"));
            if (stack.isEmpty() && !(NETEX.equals(ns) && "PublicationDelivery".equals(local))) {
                fail(file + ": root is {" + ns + "}" + local + ", not netex:PublicationDelivery");
            }
            Frame parent = stack.isEmpty() ? null : stack.getLast();
            stack.add(frame);

            if (parent != null && parent.pending != null) {
                for (Pending p : parent.pending) {
                    List<Field> fields = p.constraint.fields;
                    for (int i = 0; i < fields.size(); i++) {
                        Field fd = fields.get(i);
                        if (fd.type() == 'c' && fd.name().equals(local) && fd.ns().equals(ns)) {
                            if (frame.childOf == null) {
                                frame.childOf = new ArrayList<>();
                            }
                            frame.childOf.add(p);
                            frame.text = new StringBuilder();
                        }
                    }
                }
            }

            List<PathMatch> candidates = byLastStep.get(local);
            if (candidates == null || stack.size() < 2) {
                return; // the root itself is never selected: .// starts below the host
            }
            for (PathMatch m : candidates) {
                Constraint c = m.constraint();
                if ((c.kind == Kind.KEYREF) != keyrefs || !matches(m.steps())) {
                    continue;
                }
                List<Field> fields = c.fields;
                Pending p = new Pending(c, frame);
                boolean deferred = false;
                for (int i = 0; i < fields.size(); i++) {
                    Field fd = fields.get(i);
                    if (fd.type() == 'a') {
                        p.values[i] = r.getAttributeValue(null, fd.name());
                        p.seen[i] = p.values[i] != null;
                    } else {
                        deferred = true;
                        if (fd.type() == 's') {
                            frame.text = new StringBuilder();
                        }
                    }
                }
                if (deferred) {
                    if (frame.pending == null) {
                        frame.pending = new ArrayList<>();
                    }
                    frame.pending.add(p);
                } else {
                    complete(p);
                }
            }
        }

        boolean matches(List<Step> steps) {
            int n = steps.size();
            if (stack.size() - 1 < n) {
                return false; // every step has to sit below the root
            }
            for (int i = 0; i < n; i++) {
                Frame fr = stack.get(stack.size() - n + i);
                Step st = steps.get(i);
                if (!st.local().equals(fr.local) || !st.ns().equals(fr.ns)) {
                    return false;
                }
            }
            return true;
        }

        void end() {
            Frame frame = stack.removeLast();
            if (frame.childOf != null) {
                String value = frame.text.toString();
                for (Pending p : frame.childOf) {
                    List<Field> fields = p.constraint.fields;
                    for (int i = 0; i < fields.size(); i++) {
                        Field fd = fields.get(i);
                        if (fd.type() == 'c' && fd.name().equals(frame.local) && fd.ns().equals(frame.ns)) {
                            if (p.seen[i]) {
                                error(p.constraint, "field " + fd.name() + " matches more than one element", p.frame);
                            }
                            p.values[i] = value;
                            p.seen[i] = true;
                        }
                    }
                }
            }
            if (frame.pending != null) {
                for (Pending p : frame.pending) {
                    List<Field> fields = p.constraint.fields;
                    for (int i = 0; i < fields.size(); i++) {
                        if (fields.get(i).type() == 's') {
                            p.values[i] = frame.text.toString();
                            p.seen[i] = true;
                        }
                    }
                    complete(p);
                }
            }
        }

        void complete(Pending p) {
            Constraint c = p.constraint;
            StringBuilder tuple = new StringBuilder();
            for (int i = 0; i < p.values.length; i++) {
                if (!p.seen[i]) {
                    if (c.kind == Kind.KEY) {
                        error(c, "no value for field " + describe(c.fields.get(i)), p.frame);
                    }
                    return; // unique/keyref: an element lacking a field is not checked
                }
                if (i > 0) {
                    tuple.append('\u001F');
                }
                tuple.append(collapse(p.values[i]));
            }
            String t = tuple.toString();
            c.checked++;
            if (c.kind == Kind.KEYREF) {
                if (!c.referred.table.contains(t)) {
                    error(c, "value [" + t.replace('\u001F', ',') + "] not found in " + c.refer, p.frame);
                }
            } else if (!c.table.add(t)) {
                error(c, "duplicate value [" + t.replace('\u001F', ',') + "]", p.frame);
            }
        }

        void error(Constraint c, String message, Frame at) {
            c.errors++;
            if (c.errors <= MAX_REPORTED_PER_CONSTRAINT) {
                System.out.printf("%s: [error] %s %s: %s at %s%n", file, c.kind.name().toLowerCase(), c.name,
                    message, context(at));
            } else if (c.errors == MAX_REPORTED_PER_CONSTRAINT + 1) {
                System.out.printf("%s: [error] %s: further errors counted, not printed%n", file, c.name);
            }
        }

        /** Line numbers are useless in single-line multi-GB exports, so name the element and nearest ids. */
        String context(Frame at) {
            StringBuilder sb = new StringBuilder(at.local);
            if (at.id != null) {
                sb.append("[@id='").append(at.id).append("']");
            }
            for (int i = stack.size() - 1; i >= 0; i--) {
                Frame fr = stack.get(i);
                if (fr != at && fr.id != null) {
                    sb.append(" in ").append(fr.local).append("[@id='").append(fr.id).append("']");
                    break;
                }
            }
            return sb.toString();
        }
    }

    static String describe(Field f) {
        return switch (f.type()) {
            case 'a' -> "@" + f.name();
            case 's' -> ".";
            default -> f.name();
        };
    }

    /** xsd whitespace collapse; the common case (no whitespace at all) returns s unchanged. */
    static String collapse(String s) {
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r') {
                return s.strip().replaceAll("[ \t\n\r]+", " ");
            }
        }
        return s;
    }
}
