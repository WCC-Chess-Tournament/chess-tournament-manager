# Run from a checkout with a successful Maven test build. See README.md.
[CmdletBinding()]
param([switch] $PackOnly)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$project = Split-Path -Parent $PSScriptRoot
$docs = Join-Path $project 'target/javadoc'
$module = 'com.chesstournamentmanager'
$package = Join-Path $docs "$module/com/chesstournamentmanager"
$utf8 = [Text.UTF8Encoding]::new($false)

function New-ApiPages {
    # Surefire records the resolved, platform-specific JARs, including JavaFX and JUnit.
    $report = Get-ChildItem -Path 'target/surefire-reports/TEST-*.xml' | Select-Object -First 1
    if (!$report) { throw 'Run the Maven wrapper with clean test before generating Javadoc.' }
    $properties = ([xml][IO.File]::ReadAllText($report.FullName)).testsuite.properties.property
    $separator = [IO.Path]::PathSeparator
    $paths = ($properties | Where-Object name -eq 'jdk.module.path').value.Split($separator)
    $modules = ($paths | Where-Object { $_.EndsWith('.jar') }) -join $separator
    $classpath = ($properties | Where-Object name -eq 'java.class.path').value
    $sources = (Get-ChildItem 'src/main/java','src/test/java' -Recurse -Filter '*.java').FullName
    $javadoc = Join-Path $env:JAVA_HOME 'bin/javadoc'
    $options = @(
        '-quiet', '-Werror', '-private', '--release', '18', '-Xdoclint:all',
        '-encoding', 'UTF-8', '-docencoding', 'UTF-8', '-charset', 'UTF-8',
        '-notimestamp', '--no-platform-links', '-noqualifier', 'all',
        '-doctitle', 'Chess Tournament Manager', '-windowtitle', 'Chess Tournament Manager',
        '-d', $docs, '--module-path', $modules, '--class-path', $classpath,
        '--add-reads', "$module=ALL-UNNAMED", '--patch-module', "$module=src/test/java",
        '-sourcepath', 'src/main/java'
    )
    & $javadoc @options @sources
    if ($LASTEXITCODE -ne 0) { throw 'Javadoc reported warnings or errors.' }
}

# Keep the standard doclet's rendered signatures, descriptions, tags and member
# details. Prefix fragment IDs so overloaded methods and equal field names work
# when all the type pages are in one document.
function Convert-ApiFragment([string] $markup, [string] $page) {
    $markup = $markup -replace '<!--[\s\S]*?-->', '' -replace ' title="[^"]*"', ''
    # JDK 18 repeats the package in some package-private constant captions.
    $markup = $markup.Replace("<span>$module.$module.", "<span>$module.")
    $markup = $markup -replace ' id="', (' id="' + $page + '--')
    $markup = $markup -replace 'href="#', ('href="#' + $page + '--')
    $markup = $markup -replace 'href="(?:[\w.]+/)*([\w.-]+)\.html#', 'href="#$1--'
    $markup = $markup -replace 'href="(?:[\w.]+/)*([\w.-]+)\.html"', 'href="#$1"'
    return ($markup -replace '[ \t]+(\r?\n)', '$1').Trim()
}

function Get-ApiDescription([string] $html, [string] $kind) {
    $section = [regex]::Match($html, '(?s)<section class="' + $kind + '-description".*?</section>')
    if (!$section.Success) { throw "Missing $kind description. Regenerate with JDK 18." }
    return $section.Value
}

Push-Location $project
try {
    if (!$PackOnly) { New-ApiPages }
    $pages = Get-ChildItem -LiteralPath $package -Filter '*.html' |
        Where-Object { $_.BaseName -notlike 'package-*' } | Sort-Object BaseName
    $links = [Text.StringBuilder]::new()
    $content = [Text.StringBuilder]::new()
    $modulePage = [IO.File]::ReadAllText((Join-Path $docs "$module/module-summary.html"))
    $packagePage = [IO.File]::ReadAllText((Join-Path $package 'package-summary.html'))
    $intro = Convert-ApiFragment (Get-ApiDescription $packagePage 'package') 'package-summary'
    $moduleInfo = Convert-ApiFragment (Get-ApiDescription $modulePage 'module') 'module-summary'
    $null = $content.AppendLine('<article id="package-summary"><div class="eyebrow">Package overview</div><h1>Chess Tournament Manager</h1>' + $intro + '<h2 id="module-summary">Module</h2>' + $moduleInfo + '</article>')

    foreach ($file in $pages) {
        $name = $file.BaseName
        $html = [IO.File]::ReadAllText($file.FullName)
        $description = Get-ApiDescription $html 'class'
        $details = [regex]::Matches($html, '(?s)<section class="detail" .*?</section>')
        if (!$details.Count) { throw "No member details found for $name" }
        $kind = if ($name.EndsWith('Test')) { 'Tests' } elseif ($name.Contains('.')) { 'Nested types' } else { 'Application' }
        $null = $links.AppendLine(('<a data-group="{0}" href="#{1}">{1}</a>' -f $kind, $name))
        $heading = $name -creplace '(?<=\.|[a-z])(?=[A-Z])', '<wbr>'
        $null = $content.AppendLine(('<article id="{0}"><div class="eyebrow">{1}</div><h1>{2}</h1>' -f $name, $kind, $heading))
        $null = $content.AppendLine((Convert-ApiFragment $description $name))
        $null = $content.AppendLine('<h2>Members</h2>')
        foreach ($detail in $details) {
            $null = $content.AppendLine((Convert-ApiFragment $detail.Value $name))
        }
        $null = $content.AppendLine('</article>')
    }

    # The standard doclet links these two appendices from member descriptions.
    foreach ($extra in 'constant-values','serialized-form') {
        $raw = [IO.File]::ReadAllText((Join-Path $docs "$extra.html"))
        $sections = [regex]::Matches($raw, '(?s)<section class="(?:constants-summary|serialized-class-details)".*?</section>')
        $title = if ($extra -eq 'constant-values') { 'Constant values' } else { 'Serialized form' }
        $null = $links.AppendLine(('<a data-group="Appendices" href="#{0}">{1}</a>' -f $extra, $title))
        $null = $content.AppendLine(('<article id="{0}"><h1>{1}</h1>' -f $extra, $title))
        foreach ($section in $sections) {
            $null = $content.AppendLine((Convert-ApiFragment $section.Value $extra))
        }
        $null = $content.AppendLine('</article>')
    }

    $template = [IO.File]::ReadAllText((Join-Path $PSScriptRoot 'javadoc-template.html'))
    $result = $template.Replace('<!-- TYPE LINKS -->', $links.ToString()).Replace('<!-- API PAGES -->', $content.ToString())
    $ids = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    foreach ($id in [regex]::Matches($result, ' id="([^"]+)"')) {
        if (!$ids.Add([Net.WebUtility]::HtmlDecode($id.Groups[1].Value))) { throw "Duplicate ID $id" }
    }
    foreach ($link in [regex]::Matches($result, ' href="([^"]+)"')) {
        $href = [Uri]::UnescapeDataString([Net.WebUtility]::HtmlDecode($link.Groups[1].Value))
        if (!$href.StartsWith('#') -or !$ids.Contains($href.Substring(1))) { throw "Broken offline link $href" }
    }
    [IO.File]::WriteAllText((Join-Path $project 'javadoc.html'), $result.Replace([string][char]13, ''), $utf8)
    Write-Output "Generated javadoc.html for $($pages.Count) types and verified all local anchors."
} finally {
    Pop-Location
}
