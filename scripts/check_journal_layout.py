"""Exercise journal recognition using Chromium's real layout engine and anonymized tables."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile

extractor = Path("apps/alerts/src/main/assets/journal-table.js").read_text(encoding="utf-8")
fixture = """<!doctype html><meta charset="utf-8"><style>
main {display:flex} table {border-collapse:collapse} td,th {box-sizing:border-box;height:28px;min-width:42px}
</style><p>Дисципліна: Example subject</p><main>
<table><tr style="height:56px"><th>№</th><th>Студенти</th></tr>
<tr><td>1</td><td>Student One</td></tr><tr><td>2</td><td>Student Two</td></tr></table>
<table><tr><th colspan="2">December</th></tr><tr><th>03</th><th>04</th></tr>
<tr><td></td><td><s>4</s></td></tr><tr><td>8</td><td>0</td></tr></table></main>
<script>
const run = new Function('window', 'return ' + SCRIPT)
const frame = {document, location: {origin:'https://isu1.khmnu.edu.ua', pathname:'/other'}, frames:[]}
const result = document.createElement('section')
result.innerHTML = run(frame)
const rows = Array.from(result.querySelectorAll('tr'), r => Array.from(r.cells, c => c.textContent))
const expected = [['№','Студенти','December / 03','December / 04'],['1','Student One','','4'],['2','Student Two','8','0']]
if (JSON.stringify(rows) === JSON.stringify(expected) && result.querySelector('s') &&
    run({...frame, location:{origin:'https://example.org'}}) === null) document.title = 'journal-layout-ok'
</script>"""
with tempfile.TemporaryDirectory() as folder:
    page = Path(folder, "test.html")
    page.write_text(fixture.replace("SCRIPT", json.dumps(extractor)), encoding="utf-8")
    result = subprocess.run([sys.argv[1], "--headless", "--disable-gpu", "--no-first-run",
                             "--user-data-dir=" + str(Path(folder, "profile")), "--dump-dom", page.as_uri()],
                            capture_output=True, timeout=45)
    if result.returncode or b"<title>journal-layout-ok</title>" not in result.stdout:
        raise SystemExit("Journal layout extraction failed")
