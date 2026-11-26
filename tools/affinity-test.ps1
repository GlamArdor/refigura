# Runs the crowd game test on fewer cores, for checking the worker count on small processors.
# usage: powershell -File tools\affinity-test.ps1 -Mask 15 -GradleArgs "-Pfiguratest.only=crowd ..."
#   Mask: processor affinity bit mask (15 = logical processors 0-3, two cores with hyper-threading)
# The mask is set on gradle and on every java process started meanwhile (the game is one of them), so
# Runtime.availableProcessors() in the game sees only those processors.
param([long]$Mask = 15, [string]$GradleArgs = "")
$root = Split-Path -Parent $PSScriptRoot
$log = Join-Path $root "build\affinity-test.log"
$gradlew = Join-Path $root "gradlew.bat"
$p = Start-Process -FilePath "cmd.exe" -ArgumentList "/c call `"$gradlew`" --no-daemon runClientGameTest $GradleArgs > `"$log`" 2>&1" -PassThru -WindowStyle Hidden -WorkingDirectory $root
$affinity = [IntPtr]::new($Mask)
$p.ProcessorAffinity = $affinity
while (-not $p.HasExited) {
    Get-CimInstance Win32_Process -Filter "Name='java.exe'" | ForEach-Object {
        try {
            $q = Get-Process -Id $_.ProcessId -ErrorAction Stop
            if ($q.ProcessorAffinity -ne $affinity) { $q.ProcessorAffinity = $affinity }
        } catch {}
    }
    Start-Sleep -Milliseconds 300
}
