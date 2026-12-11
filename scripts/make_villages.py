"""Builds relay/src/main/resources/villages.txt from GeoNames' UA.txt (download.geonames.org/export/dump/UA.zip, CC BY 4.0):
every populated place with a Cyrillic name, under its Ukrainian name and its Russian spellings, as "lon|lat|name|oblast uid|T"."""
import re
import sys

# GeoNames admin1 codes of Ukraine to the alerts.in.ua oblast uids the app uses (checked against places.txt by nearest settlement).
ADMIN = {'01': '24', '02': '25', '03': '26', '04': '9', '05': '28', '06': '13', '07': '22', '08': '23', '09': '3', '10': '15', '11': '29',
         '12': '31', '13': '14', '14': '16', '15': '27', '16': '17', '17': '18', '18': '19', '19': '5', '20': '30', '21': '20', '22': '21',
         '23': '4', '24': '8', '25': '11', '26': '12', '27': '10'}
CYRILLIC = re.compile("^[А-ЯІЇЄҐЁ][А-ЯІЇЄҐЁа-яіїєґёʼ'’ -]+$")
UKRAINIAN = re.compile('[іїєґІЇЄҐ]')


def main(source, target):
    out, seen = [], set()
    for line in open(source, encoding='utf-8'):
        f = line.rstrip('\n').split('\t')
        # Sections of cities (PPLX: Ігрень in Dnipro, Соцмісто in Zaporizhzhia) are kept, the city channels name them; abandoned and historical places are not.
        if f[6] != 'P' or f[7] in ('PPLQ', 'PPLH', 'PPLW') or f[10] not in ADMIN:
            continue
        alts = [a for a in f[3].split(',') if CYRILLIC.match(a)]
        if not alts:
            continue
        ukr = [a for a in alts if UKRAINIAN.search(a)]
        plain = [a for a in alts if not re.search('[ыэъёЫЭЁ]', a)]
        main_name = (ukr or plain or [None])[-1]
        names = ([main_name] if main_name else []) + [a for a in alts if not UKRAINIAN.search(a) and a != main_name]
        for name in names:
            name = name.replace('ʼ', "'").replace('’', "'").replace('ё', 'е').replace('Ё', 'Е')
            key = (name, round(float(f[4]), 2), round(float(f[5]), 2))
            if key in seen:
                continue
            seen.add(key)
            out.append(f"{float(f[5]):.4f}|{float(f[4]):.4f}|{name}|{ADMIN[f[10]]}|T")
    open(target, 'w', encoding='utf-8').write('\n'.join(out) + '\n')
    print(len(out))


if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2])
