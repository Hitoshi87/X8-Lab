"""Package the public project using an allowlist, without local firmware or keys."""
from pathlib import Path
import zipfile

root = Path(__file__).resolve().parents[1]
out = root / 'build' / 'X8-Lab-0.2.0-dev-source.zip'
out.parent.mkdir(exist_ok=True)
paths = [root / name for name in ('README.md','LICENSE','CONTRIBUTING.md','.gitignore','build.sh','build-boot-lab.sh','build-synthetic.sh','build-dlfixture.sh')]
allowed = {'.c','.cpp','.rc','.h','.S','.java','.xml','.py','.sh','.md','.tsv','.map','.txt','.MIT'}
for folder in ('native','app','docs','tools','tests','boot-lab','synthetic-app','dlfixture','dlfixture-app'):
    for path in sorted((root / folder).rglob('*')):
        if not path.is_file() or path.is_symlink():
            continue
        if path.name in {'HANDOFF-CODEX.md','servicemanager-audit.md'}:
            continue
        if path.suffix in allowed or path.relative_to(root).as_posix() in (
            'docs/emulator.png','docs/emulator-log.png'):
            paths.append(path)
with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
    for path in paths:
        archive.write(path, 'X8-Lab/' + path.relative_to(root).as_posix())
with zipfile.ZipFile(out) as archive:
    if archive.testzip() is not None:
        raise ValueError("Archive integrity error")
print(out, len(paths), 'files')
