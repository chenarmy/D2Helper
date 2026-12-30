# Generates the rank medal images for every end from OpenDota's rank icons
# (https://www.opendota.com/assets/images/dota2/rank_icons/, the game's own medal art).
#   powershell -File tools/rank-icons/generate.ps1 [-Proxy http://127.0.0.1:12450]
# Output:
#   medals   rank_1.png .. rank_8.png + rank_8b.png (Immortal, top 100) + rank_8c.png (Immortal, top 10)
#   stars    rank_star_1.png .. rank_star_5.png
#     web/assets/rank/ and miniprogram/assets/rank/          128 px
#     android-app/app/src/main/res/drawable-nodpi/            128 px
#     ios-app/Assets.xcassets/RankMedal<id>.imageset          1x 48 / 2x 96 / 3x 144 px  (RankMedal8b / RankMedal8c too)
#     ios-app/Assets.xcassets/RankStar<n>.imageset            1x 48 / 2x 96 / 3x 144 px
# A star sheet (rank_star_n) is a 256x256 canvas with the n stars arched over its TOP and nothing else. It is
# meant to be laid over the medal at the SAME size, both aligned at the top-left corner (that is how OpenDota
# positions it), so the whole canvas is kept. Do not crop it or repeat it per star.
param([string]$Proxy = '')
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Resolve-Path (Join-Path $here '..\..')
$cache = Join-Path $here 'cache'
New-Item -ItemType Directory -Force -Path $cache | Out-Null

function Get-Source([string]$name) {
  $file = Join-Path $cache "$name.png"
  if (-not (Test-Path $file)) {
    $args = @('-sS', '-L', '--max-time', '60', '-o', $file, "https://www.opendota.com/assets/images/dota2/rank_icons/$name.png")
    if ($Proxy) { $args = @('-x', $Proxy) + $args }
    & curl.exe @args
    if (-not (Test-Path $file)) { throw "download failed: $name" }
  }
  return $file
}

function Resize([string]$src, [int]$size, [string]$dest) {
  New-Item -ItemType Directory -Force -Path (Split-Path -Parent $dest) | Out-Null
  $img = [System.Drawing.Image]::FromFile($src)
  try {
    $bmp = New-Object System.Drawing.Bitmap($size, $size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    try {
      $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
      $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality
      $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
      $g.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality
      $g.Clear([System.Drawing.Color]::Transparent)
      $g.DrawImage($img, 0, 0, $size, $size)
    } finally { $g.Dispose() }
    $bmp.Save($dest, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
  } finally { $img.Dispose() }
}

$utf8 = New-Object System.Text.UTF8Encoding($false)
function Imageset([string]$dir, [string]$name, [string]$src, [int]$s1, [int]$s2, [int]$s3) {
  Resize $src $s1 (Join-Path $dir "$name.png")
  Resize $src $s2 (Join-Path $dir "$name@2x.png")
  Resize $src $s3 (Join-Path $dir "$name@3x.png")
  $json = @"
{
  "images" : [
    { "filename" : "$name.png", "idiom" : "universal", "scale" : "1x" },
    { "filename" : "$name@2x.png", "idiom" : "universal", "scale" : "2x" },
    { "filename" : "$name@3x.png", "idiom" : "universal", "scale" : "3x" }
  ],
  "info" : { "author" : "xcode", "version" : 1 }
}
"@
  [System.IO.File]::WriteAllText((Join-Path $dir 'Contents.json'), $json.Replace("`r`n", "`n"), $utf8)
}

function Copy-ToEnds([string]$src, [string]$id) {
  foreach ($dir in @('web\assets\rank', 'miniprogram\assets\rank')) { Resize $src 128 (Join-Path $root "$dir\$id.png") }
  Resize $src 128 (Join-Path $root "android-app\app\src\main\res\drawable-nodpi\$id.png")
}

$px = 128
$count = 0
# medals: tiers 1..8 plus the two elite Immortal medals (OpenDota: 8b = ranked 11..100, 8c = ranked 1..10)
$medals = @('1', '2', '3', '4', '5', '6', '7', '8', '8b', '8c')
foreach ($id in $medals) {
  $src = Get-Source "rank_icon_$id"
  Copy-ToEnds $src "rank_$id"
  $setName = if ($id -eq '8b') { 'RankMedal8b' } elseif ($id -eq '8c') { 'RankMedal8c' } else { "RankMedal$id" }
  Imageset (Join-Path $root "ios-app\Assets.xcassets\$setName.imageset") "rank_$id" $src 48 96 144
  $count += 4
  Write-Output ("medal rank_{0}" -f $id)
}
# stars: one sheet per star count, full canvas (see the header)
foreach ($n in 1..5) {
  $src = Get-Source "rank_star_$n"
  Copy-ToEnds $src "rank_star_$n"
  Imageset (Join-Path $root "ios-app\Assets.xcassets\RankStar$n.imageset") "rank_star_$n" $src 48 96 144
  $count += 4
}
Write-Output "star sheets 1..5"
# the old assets from the first version (a 20 px thumbnail of the whole star sheet, repeated per star) are gone
foreach ($old in @('web\assets\rank\rank_star.png', 'miniprogram\assets\rank\rank_star.png', 'android-app\app\src\main\res\drawable-nodpi\rank_star.png')) {
  $p = Join-Path $root $old
  if (Test-Path $p) { Remove-Item $p }
}
$oldSet = Join-Path $root 'ios-app\Assets.xcassets\RankStar.imageset'
if (Test-Path $oldSet) { Remove-Item -Recurse -Force $oldSet }
Write-Output "rank icons written: $count files (${px}px, iOS 48/96/144)"
