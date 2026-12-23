# Belgian NeTEx (EPIP) Validation

This repository validates Belgian NeTEx EPIP exports.

**Beta notice:** These NeTEx and SIRI exports are very much beta. Please report all issues via this repository's [Issues](../../issues) section on GitHub.

## Data sources

- **Legacy GTFS download:** https://data.gtfs.be/belgium/gtfs/be-gtfs.zip (validated with the latest [MobilityData gtfs-validator](https://github.com/MobilityData/gtfs-validator))
- **GTFS per operator, raw:** [SNCB/NMBS](https://data.gtfs.be/sncb/gtfs/be-sncb-gtfs.zip), [STIB/MIVB](https://data.gtfs.be/stib/gtfs/be-stib-gtfs.zip), [TEC](https://data.gtfs.be/tec/gtfs/be-tec-gtfs.zip), [De Lijn](https://data.gtfs.be/delijn/gtfs/be-delijn-gtfs.zip), [Eurostar](https://data.gtfs.be/eurostar/gtfs/be-eurostar-gtfs.zip), [De Waterbus](https://data.gtfs.be/dewaterbus/gtfs/be-dewaterbus-gtfs.zip). Exactly what the operator delivers, not checked and without any guarantee; a feed can be outdated or contain errors. Ids differ from those in the merged download above.
- **NeTEx EPIP network offer:** https://data.gtfs.be/belgium/netex/schedule/netex-be-network-offer.xml.gz (always the newest). The [directory](https://data.gtfs.be/belgium/netex/schedule/) has one `NeTEx_GTFSBE_network-offer_<date>.xml.gz` per day, kept for 7 days.
- **Stop place register export (EPIP):** https://data.gtfs.be/belgium/netex/stops/spr-stopplaces.zip
- **Stop accessibility export (EPIAP, stops only):** https://data.gtfs.be/belgium/netex/epiap/NeTEx_GTFSBE_epiap_latest.xml.gz (always the newest). The [directory](https://data.gtfs.be/belgium/netex/epiap/) has one `NeTEx_GTFSBE_epiap_<date>.xml.gz` per day, kept for 7 days. See [below](#epiap-stop-export).
- **SIRI:** can be received as XML on ZeroMQ XSUB `tcp://sub.gtfs.be:9200`. Envelopes start with `/SIRI`.

> **Note:** Use one ZeroMQ connection per consumer. To re-transmit internally, use [Universal](https://github.com/StichtingOpenGeo/universal).

## Validating NeTEx against NeTEx v2.0

The `Validate NeTEx v2.0` workflow checks all three exports (of the EPIAP export: the newest file) against the NeTEx v2.0.0 schema, which EPIP 2026 (CEN/TS 16614-4:2026 §9.2) points to. It replaced the check against the old EPIP XSD, which is based on NeTEx 1.3.1 and no longer maintained:

- **Grammar:** `NeTEx_publication-NoConstraint.xsd`, checked with [`scripts/XsdValidate.java`](scripts/XsdValidate.java).
- **Identity constraints:** the `xsd:key`/`unique`/`keyref` constraints of `NeTEx_publication.xsd`, checked with [`scripts/NetexIdentityCheck.java`](scripts/NetexIdentityCheck.java). It reads the constraints from the same XSD and checks them in two streaming passes, which takes minutes instead of the hours a schema validator needs on a multi-GB file. [`scripts/test-identity-check.sh`](scripts/test-identity-check.sh) shows that it reports the same violations as Xerces.
- **EPIP 2026 profile rules:** the rules of CEN/TS 16614-4:2026 that the schema cannot express (frame types and contents, one LINE per network/timetable frame, `TypeOfPlace`, quay/mode compatibility, no `Extensions`, and so on), checked with [`scripts/NetexProfileCheck.java`](scripts/NetexProfileCheck.java). Each rule cites its clause or page. [`scripts/test-profile-check.sh`](scripts/test-profile-check.sh) has one schema-valid fixture per rule that must trigger exactly that rule.

The schema is pinned to a commit, and every file's sha256 is in [`scripts/netex-xsd-v2.0.0-a94e5e17.sha256`](scripts/netex-xsd-v2.0.0-a94e5e17.sha256). Both tools are single Java files with no dependencies, so you can use them on your own NeTEx too:

```sh
javac -d build scripts/XsdValidate.java scripts/NetexIdentityCheck.java scripts/NetexProfileCheck.java
java -cp build XsdValidate <netex>/xsd/NeTEx_publication-NoConstraint.xsd file.xml
java -Xmx8g -cp build NetexIdentityCheck <netex>/xsd/NeTEx_publication.xsd file.xml
java -Xmx4g -cp build NetexProfileCheck file.xml
```

## EPIAP stop export

The stops of the stop place register with their accessibility, modelled after EPIAP (CEN/TS 16614-6:2024), so that you can start implementing it. It currently has the same stops and accessibility data as the EPIP stop place register export.

- Every `StopPlace` and `Quay` has an `AccessibilityAssessment`. `unknown` means that no source states a value; that is about half of the stops.
- It does **not** meet the EPIAP minimal level (§6.5) yet, so its frames do not carry the version `epiap:1.0`. Accessibility of journeys and vehicles, assistance, ticketing and sanitary equipment and check constraints are missing. The `Description` in the file says the same.
- Entrances, access spaces and path links are not included.
- The frame types are `epip:EU_PI_*`: EPIAP extends EPIP and defines no frame types of its own.
- The validation above covers the NeTEx schema and the EPIP profile rules, not the full EPIAP minimal level.

## Example: connecting to ZeroMQ (Python 3)

```python
import zmq
import gzip
import json

context = zmq.Context()
socket = context.socket(zmq.XSUB)
socket.connect("tcp://sub.gtfs.be:9200")

# XSUB requires subscriptions to be sent manually as a message:
# a leading 0x01 byte followed by the topic prefix to subscribe to
socket.send(b"\x01/SIRI")

print("Listening for SIRI messages...")

try:
    while True:
        frames = socket.recv_multipart()
        envelope = frames[0].decode('utf-8')
        content = b''.join(frames[1:])
        payload = gzip.decompress(content).decode('utf-8')

        print('Envelope: %s', envelope)
        print('Message: %s', payload)
except KeyboardInterrupt:
    print('Stopping...')
finally:
    socket.close()
    context.term()
```

## Example: serving SIRI to OpenTripPlanner

[`scripts/siri-server.py`](scripts/siri-server.py) listens on the ZeroMQ feed, keeps the latest state per journey/situation and serves it over HTTP:

```sh
pip install pyzmq
python3 scripts/siri-server.py 8080   # GET /siri/et and /siri/sx
```

OTP `router-config.json` (OTP 2.6+):

```json
"updaters": [
  { "type": "siri-et-lite", "feedId": "GTFSBE", "url": "http://localhost:8080/siri/et", "frequency": "30s" },
  { "type": "siri-sx-lite", "feedId": "GTFSBE", "url": "http://localhost:8080/siri/sx", "frequency": "1m" }
]
```

## Service level

All services are provided best-effort.

---

*Data generated by GTFS.be. Contains data originally published by De Lijn, De Waterbus, Eurostar, Infrabel, MIVB/STIB, NMBS/SNCB, TEC, Belgian Mobility Company and others.*
