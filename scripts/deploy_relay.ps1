param(
    [Parameter(Mandatory)][ValidatePattern('^[a-zA-Z0-9][a-zA-Z0-9._-]*$')][string]$SshAlias,
    [Parameter(Mandatory)][string]$ArtifactDirectory
)
$ErrorActionPreference = 'Stop'
$zip = Join-Path $ArtifactDirectory 'relay.zip'
$sum = (Get-Content -LiteralPath (Join-Path $ArtifactDirectory 'SHA256SUMS') -Raw).Trim()
if ($sum -notmatch '^([a-fA-F0-9]{64})\s+\*?relay\.zip$') { throw 'Unexpected SHA256SUMS format' }
$digest = $Matches[1].ToLowerInvariant()
if ((Get-FileHash $zip -Algorithm SHA256).Hash.ToLowerInvariant() -ne $digest) { throw 'Local hash mismatch' }
$unit = Join-Path $PSScriptRoot '../relay/alerts-relay.service'
$stage = (ssh -o BatchMode=yes $SshAlias 'mktemp -d /tmp/alerts-relay.XXXXXXXXXX').Trim()
if ($LASTEXITCODE -ne 0 -or $stage -notmatch '^/tmp/alerts-relay\.[A-Za-z0-9]{10}$') { throw 'Remote staging failed' }
scp -q $zip $unit "${SshAlias}:${stage}/"
if ($LASTEXITCODE -ne 0) { throw 'Upload failed' }
$install = @'
set -eu
cd "$1"
echo "$2  relay.zip" | sha256sum -c -
base=/opt/alerts-relay
dest="$base/$2"
if [ ! -d "$dest" ]; then
    unpack=$(sudo mktemp -d "$base/.unpack.XXXXXXXX")
    sudo unzip -q relay.zip -d "$unpack"
    sudo chmod 755 "$unpack" "$unpack/relay/bin/relay"
    sudo mv -T "$unpack" "$dest"
fi
sudo -u alerts-relay "$dest/relay/bin/relay" probe /var/lib/alerts-relay/probe.db
previous=$(readlink "$base/current" || true)
switch_to() {
    sudo ln -sfn "$1" "$base/.next"
    sudo mv -Tf "$base/.next" "$base/current"
}
switch_to "$dest"
sudo install -m 644 alerts-relay.service /etc/systemd/system/alerts-relay.service
sudo systemctl daemon-reload
if ! sudo systemctl enable --now alerts-relay || ! sudo systemctl restart alerts-relay; then
    if [ -n "$previous" ]; then switch_to "$previous"; sudo systemctl restart alerts-relay; fi
    exit 1
fi
rm -- relay.zip alerts-relay.service
cd /
rmdir "$1"
systemctl show alerts-relay -p ActiveState -p MemoryCurrent -p NRestarts
'@
$install.Replace("`r","") | ssh -o BatchMode=yes $SshAlias "bash -s -- $stage $digest"
if ($LASTEXITCODE -ne 0) { throw 'Remote installation failed' }
