[CmdletBinding()]
param(
    [string] $DeviceId,
    [string] $StorageName,
    [string] $Archive,
    [ValidateSet('List','Pending','Approved','FindDeparture','Receive','Receipt','PreparePhone')] [string] $ReturnAction,
    [switch] $Machine,
    [string] $Name,
    [string] $LocalDirectory
)

$ErrorActionPreference = 'Stop'
if ($Machine) { [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false) }
Add-Type -AssemblyName System.Runtime.WindowsRuntime
$storageDevice = [Windows.Devices.Portable.StorageDevice, Windows.Devices.Portable, ContentType=WindowsRuntime]
$discovery = [Windows.Devices.Enumeration.DeviceInformation, Windows.Devices.Enumeration, ContentType=WindowsRuntime]
$deviceList = [Windows.Devices.Enumeration.DeviceInformationCollection, Windows.Devices.Enumeration, ContentType=WindowsRuntime]
$folderType = [Windows.Storage.StorageFolder, Windows.Storage, ContentType=WindowsRuntime]
$fileType = [Windows.Storage.StorageFile, Windows.Storage, ContentType=WindowsRuntime]
$folderList = [System.Collections.Generic.IReadOnlyList`1].MakeGenericType($folderType)
$asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and
    $_.GetParameters()[0].ParameterType.Name -ceq 'IAsyncOperation`1'
} | Select-Object -First 1

function Wait-Operation($operation, [Type] $resultType) {
    $task = $asTask.MakeGenericMethod($resultType).Invoke($null, @($operation))
    return ,$task.GetAwaiter().GetResult()
}

function Get-MtpPhone {
    $query = $discovery::FindAllAsync($storageDevice::GetDeviceSelector(), [string[]]@('System.Devices.DeviceInstanceId'))
    $interfaces = Wait-Operation $query $deviceList
    foreach ($entry in $interfaces) {
        if (-not $entry.Id.StartsWith('\\?\USB#', [StringComparison]::OrdinalIgnoreCase)) { continue }
        $instance = ($entry.Properties | Where-Object Key -eq 'System.Devices.DeviceInstanceId').Value
        $compatible = (Get-PnpDeviceProperty -InstanceId $instance -KeyName 'DEVPKEY_Device_CompatibleIds' -ErrorAction SilentlyContinue).Data
        if ($compatible -notcontains 'USB\MS_COMP_MTP' -and $entry.Name -notmatch '\bMTP\b|Media Transfer Protocol') { continue }
        $root = $storageDevice::FromId($entry.Id)
        [pscustomobject]@{ Name = $root.DisplayName; Id = $entry.Id; Root = $root }
    }
}

$phones = @(Get-MtpPhone)
if ($DeviceId) { $phones = @($phones | Where-Object Id -eq $DeviceId) }
if ($phones.Count -eq 0) { throw 'USB File Transfer belum terdeteksi. Sambungkan kabel, buka kunci HP, pilih Transfer file, lalu periksa ulang.' }
if ($phones.Count -gt 1) {
    $phones | Select-Object Name, Id | Format-List | Out-Host
    throw 'Pilih satu HP dengan -DeviceId.'
}
$phone = $phones[0]
$stores = Wait-Operation ($phone.Root.GetFoldersAsync()) $folderList
if ($stores.Count -eq 0) { throw 'Penyimpanan belum tersedia. Buka kunci HP, izinkan akses file, lalu periksa ulang.' }
if ($StorageName) {
    $choices = @($stores | Where-Object { $_.Name -eq $StorageName -or $_.DisplayName -eq $StorageName })
} elseif ($stores.Count -eq 1) {
    if ($stores[0].Name -match '\bSD\b|removable|portable storage|kartu memori') {
        throw 'Hanya penyimpanan eksternal terlihat. Buka penyimpanan internal HP lalu periksa ulang.'
    }
    $choices = @($stores[0])
} else {
    $choices = @($stores | Where-Object Name -Match 'internal|penyimpanan bersama')
}
if ($choices.Count -ne 1) {
    $stores | Select-Object Name | Format-Table | Out-Host
    throw 'Pilih penyimpanan internal dengan -StorageName.'
}
$store = $choices[0]
$storeLabel = $store.DisplayName
$null = Wait-Operation ($store.GetFoldersAsync()) $folderList
$binding = [pscustomobject]@{ Status = 'READY'; Phone = $phone.Name; DeviceId = $phone.Id; Storage = $storeLabel }
if (!$Machine) { $binding | Format-List | Out-Host }
elseif (!$ReturnAction) { $binding | ConvertTo-Json -Compress; return }
if ($ReturnAction) {
    $returnSkill = Join-Path (Split-Path (Split-Path $PSScriptRoot -Parent) -Parent) 'move-session-to-laptop'
    & (Join-Path $returnSkill 'scripts/return-mtp.ps1')
    return
}
if (-not $Archive) { return }

$source = Get-Item -LiteralPath $Archive
if ($source -isnot [IO.FileInfo] -or $source.Extension -ne '.zip') { throw 'Pilih file ZIP sesi di laptop.' }
$expected = (Get-FileHash -Algorithm SHA256 -LiteralPath $source.FullName).Hash
$open = [Windows.Storage.CreationCollisionOption, Windows.Storage, ContentType=WindowsRuntime]::OpenIfExists
$target = Wait-Operation ($store.CreateFolderAsync('agent_sessions', $open)) $folderType
$fileList = [System.Collections.Generic.IReadOnlyList`1].MakeGenericType($fileType)
$existing = Wait-Operation ($target.GetFilesAsync()) $fileList
$remote = $existing | Where-Object Name -eq $source.Name | Select-Object -First 1
if (-not $remote) {
    $local = Wait-Operation ($fileType::GetFileFromPathAsync($source.FullName)) $fileType
    $noOverwrite = [Windows.Storage.NameCollisionOption, Windows.Storage, ContentType=WindowsRuntime]::FailIfExists
    $null = Wait-Operation ($local.CopyAsync($target, $source.Name, $noOverwrite)) $fileType
}
$remote = Wait-Operation ($target.GetFileAsync($source.Name)) $fileType
$stream = [System.IO.WindowsRuntimeStorageExtensions]::OpenStreamForReadAsync($remote).GetAwaiter().GetResult()
try {
    $actual = (Get-FileHash -Algorithm SHA256 -InputStream $stream).Hash
} finally {
    $stream.Dispose()
}
if ($actual -ne $expected) { throw 'SHA-256 file di HP berbeda. Salinan laptop tetap tersedia. Periksa benturan nama atau transfer yang terputus.' }
[pscustomobject]@{
    Status = 'VERIFIED'; Phone = $phone.Name; Path = "$storeLabel/agent_sessions/$($source.Name)"; SHA256 = $actual
} | Format-List
