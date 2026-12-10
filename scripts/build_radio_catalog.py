"""Build the bundled radio catalog from the two public ANFR ZIP archives."""
import argparse
import csv
import io
from pathlib import Path
from zipfile import ZipFile


def rows(archive, table):
    with archive.open(f"SUP_{table}.txt") as binary:
        with io.TextIOWrapper(binary, encoding="utf-8-sig") as source:
            yield from csv.DictReader(source, delimiter=";")


def coordinate(row, axis, sign_field, negative):
    degrees, minutes, seconds = (float(row[f"COR_NB_{part}_{axis}"]) for part in ("DG", "MN", "SC"))
    return (degrees + minutes / 60 + seconds / 3600) * (-1 if row[sign_field] in negative else 1)


def generate(data, reference):
    with ZipFile(data) as archive, ZipFile(reference) as ref:
        systems = {"FM": "FM", "RDF T-DAB": "DAB"}
        emitters = {row["EMR_ID"]: row for row in rows(archive, "EMETTEUR")
                    if row["EMR_LB_SYSTEME"] in systems}
        wanted_antennas = {row["AER_ID"] for row in emitters.values()}
        antennas = {row["AER_ID"]: row["SUP_ID"] for row in rows(archive, "ANTENNE")
                    if row["AER_ID"] in wanted_antennas}
        wanted_supports = set(antennas.values())
        supports = {row["SUP_ID"]: row for row in rows(archive, "SUPPORT")
                    if row["SUP_ID"] in wanted_supports}
        wanted_stations = {row["STA_NM_ANFR"] for row in emitters.values()}
        stations = {row["STA_NM_ANFR"]: row["ADM_ID"] for row in rows(archive, "STATION")
                    if row["STA_NM_ANFR"] in wanted_stations}
        operators = {row["ADM_ID"]: row["ADM_LB_NOM"] for row in rows(ref, "EXPLOITANT")}
        seen = set()
        for band in rows(archive, "BANDE"):
            emitter = emitters.get(band["EMR_ID"])
            if not emitter or band["BAN_FG_UNITE"] != "M":
                continue
            support_id = antennas.get(emitter["AER_ID"])
            support = supports.get(support_id)
            if not support:
                continue
            try:
                low, high = (float(band[f"BAN_NB_F_{end}"].replace(",", ".")) for end in ("DEB", "FIN"))
                latitude = coordinate(support, "LAT", "COR_CD_NS_LAT", "S")
                longitude = coordinate(support, "LON", "COR_CD_EW_LON", "WO")
            except ValueError:
                continue
            technology = systems[emitter["EMR_LB_SYSTEME"]]
            frequency = (low + high) / 2
            if technology == "FM" and not 87.5 <= frequency <= 108:
                continue
            if technology == "DAB" and not 174 <= frequency <= 240:
                continue
            operator = operators.get(stations.get(emitter["STA_NM_ANFR"]), "")
            site = support["ADR_LB_LIEU"] or support["ADR_LB_ADD1"] or support["ADR_NM_CP"]
            record = (support_id, f"{latitude:.6f}", f"{longitude:.6f}", technology,
                      f"{low:g}" if low == high else f"{low:g}–{high:g}", operator, site, emitter["EMR_DT_SERVICE"])
            if record[:6] in seen:
                continue
            seen.add(record[:6])
            yield record


def clean(value):
    return " ".join((value or "").split())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("data", type=Path)
    parser.add_argument("reference", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    records = sorted(generate(args.data, args.reference))
    if {record[3] for record in records} != {"FM", "DAB"}:
        parser.error("Le catalogue doit contenir les deux technologies.")
    with args.output.open("w", encoding="utf-8", newline="") as output:
        for record in records:
            output.write("\t".join(map(clean, record)) + "\n")
    print(f"{len(records)} diffusions ; {len({record[0] for record in records})} supports")


if __name__ == "__main__":
    main()
