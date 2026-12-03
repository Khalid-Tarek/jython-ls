$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$extension = Join-Path $repo 'clients/vscode'
Push-Location $repo
try {
    $gradle = if ($env:OS -eq 'Windows_NT') { Join-Path $repo 'gradlew.bat' } else { Join-Path $repo 'gradlew' }
    & $gradle ':server:jar'
    if ($LASTEXITCODE -ne 0) { throw 'Gradle server jar build failed.' }
    $serverJar = Get-ChildItem (Join-Path $repo 'server/build/libs') -Filter 'jython-ls-server-*.jar' | Select-Object -First 1
    if (-not $serverJar) { throw 'Server jar was not produced.' }
    $bundle = Join-Path $extension 'server'
    New-Item -ItemType Directory -Path $bundle -Force | Out-Null
    Copy-Item -LiteralPath $serverJar.FullName -Destination (Join-Path $bundle 'jython-ls-server.jar') -Force
    Push-Location $extension
    try {
        npm ci
        if ($LASTEXITCODE -ne 0) { throw 'npm ci failed.' }
        npm run compile
        if ($LASTEXITCODE -ne 0) { throw 'TypeScript compilation failed.' }
        $version = (Get-Content package.json -Raw | ConvertFrom-Json).version
        npx @vscode/vsce package --out "jython-ls-$version.vsix"
        if ($LASTEXITCODE -ne 0) { throw 'VS Code packaging failed.' }
    } finally { Pop-Location }
} finally { Pop-Location }
