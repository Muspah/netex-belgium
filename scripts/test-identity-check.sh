#!/usr/bin/env bash
# Proves NetexIdentityCheck equivalent to Xerces on NeTEx_publication.xsd (Muspah/ndov#229): each fixture
# below is checked by both, and the multiset of violated constraint names must be identical.
# Fixtures are tiny, so Xerces is fast here; the point of NetexIdentityCheck is the multi-GB exports.
#
# Usage: scripts/test-identity-check.sh <netex-xsd-dir>   (the dir holding NeTEx_publication.xsd)
set -euo pipefail
XSD_DIR=$1
here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
javac -d "$tmp/build" "$here/XsdValidate.java" "$here/NetexIdentityCheck.java"

cat > "$tmp/base.xml" <<'EOF'
<?xml version="1.0" encoding="UTF-8"?>
<PublicationDelivery xmlns="http://www.netex.org.uk/netex" version="2.0">
  <PublicationTimestamp>2026-12-03T00:00:00Z</PublicationTimestamp>
  <ParticipantRef>test</ParticipantRef>
  <dataObjects>
    <CompositeFrame version="1" id="T:CompositeFrame:1">
      <codespaces>
        <Codespace id="t"><Xmlns>T</Xmlns><XmlnsUrl>http://example.org/t</XmlnsUrl></Codespace>
      </codespaces>
      <frames>
        <ServiceCalendarFrame version="1" id="T:ServiceCalendarFrame:1">
          <operatingDays>
            <OperatingDay version="1" id="T:OperatingDay:1"><CalendarDate>2026-12-03</CalendarDate></OperatingDay>
            <OperatingDay version="1" id="T:OperatingDay:2"><CalendarDate>2026-12-04</CalendarDate></OperatingDay>
          </operatingDays>
        </ServiceCalendarFrame>
        <ServiceFrame version="1" id="T:ServiceFrame:1">
          <lines>
            <Line version="1" id="T:Line:1"><Name>L1</Name><TransportMode>bus</TransportMode></Line>
          </lines>
          <scheduledStopPoints>
            <ScheduledStopPoint version="1" id="T:ScheduledStopPoint:1"><Name>A</Name></ScheduledStopPoint>
            <ScheduledStopPoint version="1" id="T:ScheduledStopPoint:2"><Name>B</Name></ScheduledStopPoint>
          </scheduledStopPoints>
          <journeyPatterns>
            <ServiceJourneyPattern version="1" id="T:ServiceJourneyPattern:1">
              <RouteView><LineRef ref="T:Line:1" version="1"/></RouteView>
              <pointsInSequence>
                <StopPointInJourneyPattern version="1" id="T:StopPointInJourneyPattern:1" order="1"><ScheduledStopPointRef ref="T:ScheduledStopPoint:1" version="1"/></StopPointInJourneyPattern>
                <StopPointInJourneyPattern version="1" id="T:StopPointInJourneyPattern:2" order="2"><ScheduledStopPointRef ref="T:ScheduledStopPoint:2" version="1"/></StopPointInJourneyPattern>
              </pointsInSequence>
            </ServiceJourneyPattern>
          </journeyPatterns>
        </ServiceFrame>
      </frames>
    </CompositeFrame>
  </dataObjects>
</PublicationDelivery>
EOF

# name|expected errors (0 = must pass both)|sed script applied to base.xml
cases=(
  'valid|0|'
  'duplicate-key-and-dangling-ref|7|s/id="T:ScheduledStopPoint:2"/id="T:ScheduledStopPoint:1"/; s/ref="T:Line:1"/ref="T:Line:9"/'
  'key-missing-version|5|s/<ScheduledStopPoint version="1" id="T:ScheduledStopPoint:2">/<ScheduledStopPoint id="T:ScheduledStopPoint:2">/'
  'duplicate-xmlns-self-field|1|s#</Codespace>#&<Codespace id="u"><Xmlns>T</Xmlns><XmlnsUrl>http://example.org/u</XmlnsUrl></Codespace>#'
  'duplicate-calendar-date-child-field|1|s#2026-12-04#2026-12-03#'
  'same-id-other-version|0|s/<ScheduledStopPoint version="1" id="T:ScheduledStopPoint:2">/<ScheduledStopPoint version="2" id="T:ScheduledStopPoint:1">/; s/ref="T:ScheduledStopPoint:2" version="1"/ref="T:ScheduledStopPoint:1" version="2"/'
  'external-ref-not-checked|0|s/<LineRef ref="T:Line:1" version="1"\/>/<LineRef ref="T:Line:9" versionRef="1"\/>/'
  'ref-without-version-not-checked|0|s/<LineRef ref="T:Line:1" version="1"\/>/<LineRef ref="T:Line:9"\/>/'
)

failed=0
for c in "${cases[@]}"; do
  IFS='|' read -r name expected script <<< "$c"
  f="$tmp/$name.xml"
  sed "$script" "$tmp/base.xml" > "$f"
  # Constraint names: from Xerces' messages, and from our "[error] <kind> <name>:" lines.
  xerces=$(java -cp "$tmp/build" XsdValidate "$XSD_DIR/NeTEx_publication.xsd" "$f" | grep -oP 'identity constraint "\K[^"]+|Key '"'"'\K[^'"'"']+|<key name="\K[^"]+' | sort || true)
  grammar=$(java -cp "$tmp/build" XsdValidate "$XSD_DIR/NeTEx_publication-NoConstraint.xsd" "$f" | grep -c '\[error\]' || true)
  ours=$(java -cp "$tmp/build" NetexIdentityCheck "$XSD_DIR/NeTEx_publication.xsd" "$f" | grep -oP '\[error\] (key|unique|keyref) \K[^:]+' | sort || true)
  n=$(grep -c . <<< "$ours" || true)
  if [[ "$xerces" != "$ours" || "$n" != "$expected" || "$grammar" != 0 ]]; then
    failed=1
    echo "FAIL $name: expected $expected, ours $n, grammar errors $grammar"
    diff <(echo "$xerces") <(echo "$ours") | sed 's/^/  /' || true
  else
    echo "ok   $name ($n)"
  fi
done
exit $failed
