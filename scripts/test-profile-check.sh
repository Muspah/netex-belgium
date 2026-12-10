#!/usr/bin/env bash
# One fixture per profile rule (Muspah/ndov#229): a mutation of a compliant mini network offer that the
# NeTEx v2.0 XSD still accepts (grammar AND identity constraints), and that NetexProfileCheck must reject
# with exactly the listed rules. Proves each rule fires, and fires alone.
#
# Usage: scripts/test-profile-check.sh <netex-xsd-dir>   (the dir holding NeTEx_publication.xsd)
set -euo pipefail
XSD_DIR=$1
here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
javac -d "$tmp/build" "$here/XsdValidate.java" "$here/NetexProfileCheck.java"

cat > "$tmp/base.xml" <<'EOF'
<PublicationDelivery xmlns="http://www.netex.org.uk/netex" xmlns:gml="http://www.opengis.net/gml/3.2" version="2.0">
  <PublicationTimestamp>2026-12-03T00:00:00Z</PublicationTimestamp>
  <ParticipantRef>test</ParticipantRef>
  <dataObjects>
    <CompositeFrame version="1" id="T:CompositeFrame:1">
      <ValidBetween><FromDate>2026-12-01T00:00:00</FromDate></ValidBetween>
      <TypeOfFrameRef ref="epip:EU_PI_NETWORK_OFFER" versionRef="1.0"/>
      <codespaces>
        <Codespace id="t"><Xmlns>T</Xmlns><XmlnsUrl>http://example.org/t</XmlnsUrl></Codespace>
      </codespaces>
      <FrameDefaults>
        <DefaultCodespaceRef ref="t"/>
        <DefaultDataSourceRef ref="T:DataSource:1"/>
      </FrameDefaults>
      <frames>
        <ResourceFrame version="1" id="T:ResourceFrame:1">
          <TypeOfFrameRef ref="epip:EU_PI_COMMON" versionRef="1.0"/>
          <dataSources>
            <DataSource version="1" id="T:DataSource:1"><Name>Test</Name><Email>data@example.org</Email></DataSource>
          </dataSources>
          <responsibilitySets>
            <ResponsibilitySet version="1" id="T:ResponsibilitySet:1">
              <roles>
                <ResponsibilityRoleAssignment version="1" id="T:ResponsibilityRoleAssignment:1">
                  <ResponsibleOrganisationRef ref="T:Operator:1" version="1"/>
                </ResponsibilityRoleAssignment>
              </roles>
            </ResponsibilitySet>
          </responsibilitySets>
          <organisations>
            <Operator version="1" id="T:Operator:1">
              <Name>Op</Name>
              <ContactDetails><Url>http://example.org</Url></ContactDetails>
              <OrganisationType>operator</OrganisationType>
            </Operator>
          </organisations>
        </ResourceFrame>
        <SiteFrame version="1" id="T:SiteFrame:1">
          <TypeOfFrameRef ref="epip:EU_PI_STOP" versionRef="1.0"/>
          <stopPlaces>
            <StopPlace version="1" id="T:StopPlace:G">
              <Name>General</Name>
              <placeTypes><TypeOfPlaceRef ref="epip:general" versionRef="1.0"/></placeTypes>
              <StopPlaceType>busStation</StopPlaceType>
            </StopPlace>
            <StopPlace version="1" id="T:StopPlace:M">
              <Name>Mono</Name>
              <placeTypes><TypeOfPlaceRef ref="epip:monomodal" versionRef="1.0"/></placeTypes>
              <ParentSiteRef ref="T:StopPlace:G" version="1"/>
              <TransportMode>bus</TransportMode>
              <StopPlaceType>onstreetBus</StopPlaceType>
              <quays>
                <Quay version="1" id="T:Quay:1"><Name>Q1</Name><QuayType>busStop</QuayType></Quay>
                <Quay version="1" id="T:Quay:2"><Name>Q2</Name><QuayType>busBay</QuayType></Quay>
              </quays>
            </StopPlace>
          </stopPlaces>
        </SiteFrame>
        <ServiceCalendarFrame version="1" id="T:ServiceCalendarFrame:1">
          <TypeOfFrameRef ref="epip:EU_PI_CALENDAR" versionRef="1.0"/>
          <ServiceCalendar version="1" id="T:ServiceCalendar:1">
            <FromDate>2026-12-01</FromDate><ToDate>2026-12-31</ToDate>
            <dayTypes><DayType version="1" id="T:DayType:1"/></dayTypes>
          </ServiceCalendar>
        </ServiceCalendarFrame>
        <ServiceFrame version="1" id="T:ServiceFrame:1">
          <TypeOfFrameRef ref="epip:EU_PI_NETWORK" versionRef="1.0"/>
          <lines>
            <Line version="1" id="T:Line:1"><Name>L1</Name><TransportMode>bus</TransportMode></Line>
          </lines>
          <scheduledStopPoints>
            <ScheduledStopPoint version="1" id="T:ScheduledStopPoint:1"><Name>A</Name><Location><Longitude>4.35</Longitude><Latitude>50.85</Latitude></Location></ScheduledStopPoint>
            <ScheduledStopPoint version="1" id="T:ScheduledStopPoint:2"><Name>B</Name><Location><Longitude>4.36</Longitude><Latitude>50.86</Latitude></Location></ScheduledStopPoint>
          </scheduledStopPoints>
          <serviceLinks>
            <ServiceLink version="1" id="T:ServiceLink:1-2">
              <FromPointRef ref="T:ScheduledStopPoint:1" version="1"/>
              <ToPointRef ref="T:ScheduledStopPoint:2" version="1"/>
            </ServiceLink>
          </serviceLinks>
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
        <TimetableFrame version="1" id="T:TimetableFrame:1">
          <TypeOfFrameRef ref="epip:EU_PI_TIMETABLE" versionRef="1.0"/>
          <vehicleJourneys>
            <ServiceJourney version="1" id="T:ServiceJourney:1">
              <dayTypes><DayTypeRef ref="T:DayType:1" version="1"/></dayTypes>
              <ServiceJourneyPatternRef ref="T:ServiceJourneyPattern:1" version="1"/>
              <OperatorRef ref="T:Operator:1" version="1"/>
              <passingTimes>
                <TimetabledPassingTime version="1" id="T:TimetabledPassingTime:1"><StopPointInJourneyPatternRef ref="T:StopPointInJourneyPattern:1" version="1"/><DepartureTime>08:00:00</DepartureTime></TimetabledPassingTime>
                <TimetabledPassingTime version="1" id="T:TimetabledPassingTime:2"><StopPointInJourneyPatternRef ref="T:StopPointInJourneyPattern:2" version="1"/><ArrivalTime>08:05:00</ArrivalTime></TimetabledPassingTime>
              </passingTimes>
            </ServiceJourney>
          </vehicleJourneys>
        </TimetableFrame>
      </frames>
    </CompositeFrame>
  </dataObjects>
</PublicationDelivery>
EOF

# name|rules that must fire (comma-separated, empty = none)|sed script applied to base.xml
cases=(
  'compliant||'
  'unknown-type-of-frame|G18-type-of-frame|s#epip:EU_PI_NETWORK_OFFER#epip:EU_PI_FOO#'
  'composite-lacks-timetable|T132-composite-contents|/<TimetableFrame/,/<\/TimetableFrame>/d'
  'class-in-wrong-frame|G20-class-in-frame|s#</serviceLinks>#&<timingPoints><TimingPoint version="1" id="T:TimingPoint:1"><Location><Longitude>4.35</Longitude><Latitude>50.85</Latitude></Location></TimingPoint></timingPoints>#'
  'two-lines-in-network-frame|T130-single-line|s#</lines>#<Line version="1" id="T:Line:2"><Name>L2</Name><TransportMode>bus</TransportMode></Line>&#'
  'extensions|G04-no-extensions|s#<Line version="1" id="T:Line:1">#&<Extensions/>#'
  'keylist|G05-keylist|s#<Line version="1" id="T:Line:1">#&<keyList><KeyValue><Key>source</Key><Value>x</Value></KeyValue></keyList>#'
  'status-inactive|G02-status-active|s#<Line version="1" id="T:Line:1">#<Line version="1" id="T:Line:1" status="inactive">#'
  'modification-delete|S812-no-delta|s#<Line version="1" id="T:Line:1">#<Line version="1" id="T:Line:1" modification="delete">#'
  'frame-version-any|G06-frame-version|s#<ServiceFrame version="1"#<ServiceFrame version="any"#'
  'frame-validity-without-fromdate|G11-frame-fromdate|s#<ValidBetween><FromDate>2026-12-01T00:00:00</FromDate></ValidBetween>#<ValidBetween><ToDate>2026-12-31T00:00:00</ToDate></ValidBetween>#'
  'units-simetres|G21-units|s#<DefaultDataSourceRef ref="T:DataSource:1"/>#&<DefaultSystemOfUnits>SiMetres</DefaultSystemOfUnits>#'
  'mode-ferry|G25-vehicle-mode|s#<Name>L1</Name><TransportMode>bus</TransportMode>#<Name>L1</Name><TransportMode>ferry</TransportMode>#'
  'type-of-place-example-spelling|G30-type-of-place|s#epip:monomodal"#epip:monomodal_stop_place"#'
  'monomodal-without-quay|T140E-stop-hierarchy|/<quays>/,/<\/quays>/d'
  'quay-without-quay-type||s#<QuayType>busBay</QuayType>##'
  'boarding-position-with-quay-type||s#<QuayType>busBay</QuayType>#&<boardingPositions><BoardingPosition version="1" id="T:BoardingPosition:1"><Name>B1</Name></BoardingPosition></boardingPositions>#'
  'boarding-position-without-quay-type|A133-boarding-quay-type|s#<QuayType>busBay</QuayType>#<boardingPositions><BoardingPosition version="1" id="T:BoardingPosition:1"><Name>B1</Name></BoardingPosition></boardingPositions>#'
  'quay-type-not-in-table-39|G29-quay-mode|s#<QuayType>busBay</QuayType>#<QuayType>busPlatform</QuayType>#'
  'inline-quay-with-parent-ref|G13-no-parent-ref|s#<QuayType>busStop</QuayType>#<SiteRef ref="T:StopPlace:M" version="1"/>&#'
  'point-without-location|G23-point-location|s#<Name>B</Name><Location><Longitude>4.36</Longitude><Latitude>50.86</Latitude></Location>#<Name>B</Name>#'
  'operator-without-type|G44-organisation|/<OrganisationType>operator<\/OrganisationType>/d'
  'trading-name|G42-no-trading-name|s#<Name>Op</Name>#&<TradingName>Op Ltd</TradingName>#'
  'journey-without-pattern|G54-sj-pattern|/<ServiceJourneyPatternRef/d'
  'journey-without-passing-times|G55-sj-passing-times|/<passingTimes>/,/<\/passingTimes>/d'
  'onward-link-on-single-link-hop|G50-onward-link|s#<ScheduledStopPointRef ref="T:ScheduledStopPoint:1" version="1"/>#&<OnwardServiceLinkRef ref="T:ServiceLink:1-2" version="1"/>#'
  'destination-display-on-point||s#</lines>#&<destinationDisplays><DestinationDisplay version="1" id="T:DestinationDisplay:1"><FrontText>B</FrontText></DestinationDisplay></destinationDisplays>#;s#<ScheduledStopPointRef ref="T:ScheduledStopPoint:1" version="1"/>#&<DestinationDisplayRef ref="T:DestinationDisplay:1" version="1"/>#'
  'destination-display-on-pattern|G40-destination-display|s#</lines>#&<destinationDisplays><DestinationDisplay version="1" id="T:DestinationDisplay:1"><FrontText>B</FrontText></DestinationDisplay></destinationDisplays>#;s#</RouteView>#&<DestinationDisplayRef ref="T:DestinationDisplay:1" version="1"/>#'
  'order-descending|G16-order|s#id="T:StopPointInJourneyPattern:1" order="1"#id="T:StopPointInJourneyPattern:1" order="3"#'
  'partial-without-description|G26-partial|s#epip:monomodal" versionRef="1.0"/></placeTypes>#&<AccessibilityAssessment version="1" id="T:AccessibilityAssessment:1"><MobilityImpairedAccess>partial</MobilityImpairedAccess><limitations><AccessibilityLimitation><WheelchairAccess>partial</WheelchairAccess></AccessibilityLimitation></limitations></AccessibilityAssessment>#'
  'data-source-without-email|S93-data-source|s#<Email>data@example.org</Email>##'
  'no-responsibility-set|S93-responsibility-set|/<responsibilitySets>/,/<\/responsibilitySets>/d'
)

failed=0
for c in "${cases[@]}"; do
  IFS='|' read -r name expected script <<< "$c"
  f="$tmp/$name.xml"
  sed "$script" "$tmp/base.xml" > "$f"
  cmp -s "$f" "$tmp/base.xml" && [[ -n "$script" ]] && { echo "FAIL $name: mutation changed nothing"; failed=1; continue; }
  xsd=$(java -cp "$tmp/build" XsdValidate "$XSD_DIR/NeTEx_publication.xsd" "$f" | grep -cE '\[(error|fatal)\]' || true)
  rc=0; java -cp "$tmp/build" NetexProfileCheck "$f" > "$f.log" 2>&1 || rc=$?
  if (( rc > 1 )); then echo "FAIL $name: NetexProfileCheck crashed (exit $rc)"; cat "$f.log"; failed=1; continue; fi
  fired=$(awk '/^  [A-Z][0-9A-Z]*-/ && $2 > 0 {print $1}' "$f.log" | sort | paste -sd, -)
  want=$(tr ',' '\n' <<< "$expected" | sort | paste -sd, -)
  if [[ "$xsd" != 0 || "$fired" != "$want" ]]; then
    failed=1
    echo "FAIL $name: XSD errors $xsd, fired [$fired], expected [$want]"
  else
    echo "ok   $name [$fired]"
  fi
done
exit $failed
