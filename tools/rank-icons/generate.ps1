# Generates the rank medal images (8 tiers + star) for every end from OpenDota's rank icons.
#   powershell -File tools/rank-icons/generate.ps1
# Output (downscaled copies of https://www.opendota.com/assets/images/dota2/rank_icons/):
#   web/assets/rank/rank_1.png .. rank_8.png (64px) + rank_star.png (20px)
#   miniprogram/assets/rank/ (same files)
#   android-app/app/src/main/res/drawable-nodpi/rank_1.png .. + rank_star.png (64 / 20 px)
#   ios-app/Assets.xcassets/RankMedal1.imageset .. RankMedal8.imageset + RankStar.imageset (1x 32 / 2x 64 / 3x 96; star 10 / 20 / 30)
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

$count = 0
for ($tier = 1; $tier -le 8; $tier++) {
  $src = Get-Source "rank_icon_$tier"
  foreach ($dir in @('web\assets\rank', 'miniprogram\assets\rank')) { Resize $src 64 (Join-Path $root "$dir\rank_$tier.png"); $count++ }
  Resize $src 64 (Join-Path $root "android-app\app\src\main\res\drawable-nodpi\rank_$tier.png"); $count++
  Imageset (Join-Path $root "ios-app\Assets.xcassets\RankMedal$tier.imageset") "rank_$tier" $src 32 64 96; $count++
}
$star = Get-Source 'rank_star_1'
foreach ($dir in @('web\assets\rank', 'miniprogram\assets\rank')) { Resize $star 20 (Join-Path $root "$dir\rank_star.png"); $count++ }
Resize $star 20 (Join-Path $root 'android-app\app\src\main\res\drawable-nodpi\rank_star.png'); $count++
Imageset (Join-Path $root 'ios-app\Assets.xcassets\RankStar.imageset') 'rank_star' $star 10 20 30; $count++
Write-Output "rank icons written: $count files"
