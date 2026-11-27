# Invoked by phone-transfer.ps1 after it binds one physical USB MTP device and storage.
$open = [Windows.Storage.CreationCollisionOption, Windows.Storage, ContentType=WindowsRuntime]::OpenIfExists
$newName = [Windows.Storage.NameCollisionOption, Windows.Storage, ContentType=WindowsRuntime]::FailIfExists
$folder = Wait-Operation ($store.CreateFolderAsync('agent_sessions', $open)) $folderType
$fileList = [System.Collections.Generic.IReadOnlyList`1].MakeGenericType($fileType)
function Get-MtpHash($item) {
    $stream = [System.IO.WindowsRuntimeStorageExtensions]::OpenStreamForReadAsync($item).GetAwaiter().GetResult()
    try { (Get-FileHash -Algorithm SHA256 -InputStream $stream).Hash } finally { $stream.Dispose() }
}
function Send-Verified($path, $parent) {
    $source = Get-Item -LiteralPath $path
    $entries = Wait-Operation ($parent.GetFilesAsync()) $fileList
    $remote = $entries | Where-Object Name -eq $source.Name | Select-Object -First 1
    if (!$remote) {
        $local = Wait-Operation ($fileType::GetFileFromPathAsync($source.FullName)) $fileType
        $remote = Wait-Operation ($local.CopyAsync($parent, $source.Name, $newName)) $fileType
    }
    if ((Get-MtpHash $remote) -ne (Get-FileHash -LiteralPath $source.FullName).Hash) { throw "File on phone differs: $($source.Name)" }
}
switch ($ReturnAction) {
    'Pending' {
        $entries = Wait-Operation ($folder.GetFilesAsync()) $fileList
        $names = @($entries | Select-Object -ExpandProperty Name)
        foreach ($marker in $names) {
            if ($marker -notmatch '^([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})\.we-ready$') { continue }
            $id = $Matches[1]
            if ($names -contains "$id.we-return.zip" -and $names -notcontains "$id.done.txt" -and $names -notcontains "$id.blocked.txt") { $id }
        }
    }
    'FindDeparture' {
        if ($Name -notmatch '^[0-9a-f]{64}$') { throw 'Expected the departure SHA-256.' }
        $entries = Wait-Operation ($folder.GetFilesAsync()) $fileList
        foreach ($entry in $entries) {
            if ($entry.Name -like '*.we-session.zip' -and (Get-MtpHash $entry) -eq $Name) { $entry.Name; break }
        }
    }
    'Approved' {
        if ($Name -notmatch '^[0-9a-f-]{36}\.approve\.([0-9a-f]{64})$') { throw 'Invalid plan approval name.' }
        $token = $Matches[1]
        $entries = Wait-Operation ($folder.GetFilesAsync()) $fileList
        $approval = $entries | Where-Object Name -eq $Name | Select-Object -First 1
        if ($approval) {
            $stream = [System.IO.WindowsRuntimeStorageExtensions]::OpenStreamForReadAsync($approval).GetAwaiter().GetResult()
            try {
                if ($stream.Length -eq 65) {
                    $reader = [IO.StreamReader]::new($stream)
                    if ($reader.ReadToEnd() -ceq ($token + "`n")) { 'APPROVED' }
                }
            } finally { $stream.Dispose() }
        }
    }
    'List' {
        $entries = Wait-Operation ($folder.GetFilesAsync()) $fileList
        $entries | Where-Object { $_.Name -match '\.zip$' } | Select-Object -ExpandProperty Name
    }
    'Receive' {
        if (!$Name -or [IO.Path]::GetFileName($Name) -ne $Name -or $Name -notmatch '\.zip$') { throw 'Select a single session archive name.' }
        $entries = Wait-Operation ($folder.GetFilesAsync()) $fileList
        $remote = $entries | Where-Object Name -eq $Name | Select-Object -First 1
        if (!$remote) { throw "Archive unavailable on phone: $Name" }
        $destination = Get-Item -LiteralPath $LocalDirectory
        if (!$destination.PSIsContainer) { throw 'Choose a local receiving directory.' }
        $path = Join-Path $destination.FullName $Name
        if (!(Test-Path -LiteralPath $path)) {
            $local = Wait-Operation ($folderType::GetFolderFromPathAsync($destination.FullName)) $folderType
            $null = Wait-Operation ($remote.CopyAsync($local, $Name, $newName)) $fileType
        }
        if ((Get-FileHash -LiteralPath $path).Hash -ne (Get-MtpHash $remote)) { throw "Contents differ: $path. Retry in a fresh receiving directory." }
        Write-Output "VERIFIED $path"
    }
    'Receipt' {
        if ([IO.Path]::GetFileName($Archive) -notmatch '^[0-9a-f-]{36}\.(conflict|blocked|done|review)(\.[0-9a-f]{12})?\.txt$') { throw 'Select a transfer receipt.' }
        Send-Verified $Archive $folder
        Write-Output "VERIFIED agent_sessions/$([IO.Path]::GetFileName($Archive))"
    }
    'PreparePhone' {
        $script = Join-Path $returnSkill 'scripts/export-phone.sh'
        $guide = Join-Path $returnSkill 'SKILL.md'
        $kit = 'return-kit-' + (Get-FileHash $script).Hash.Substring(0,8) + (Get-FileHash $guide).Hash.Substring(0,8)
        $dest = Wait-Operation ($folder.CreateFolderAsync($kit, $open)) $folderType
        $scripts = Wait-Operation ($dest.CreateFolderAsync('scripts', $open)) $folderType
        Send-Verified $script $scripts
        Send-Verified $guide $dest
        Write-Output "VERIFIED /storage/emulated/0/agent_sessions/$kit"
    }
}
