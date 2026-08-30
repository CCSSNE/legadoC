<#
publish-oss-source.ps1 — 开源发布：把本地 own 最新提交剥离专有路径后，作为单提交快照强推到公开仓库 origin/own。

机制（与 AGENTS.md §3「双构建路线 / 开源源码发布」一致）:
  - 本地 own = 完整私有历史，是专有代码唯一副本；origin/own（公开仓库 CCSSNE/legadoC）= 清洗后的最新代码快照。
  - 本脚本在临时克隆中剥离清单所列路径，校验后注入空壳插件引导（保证公开树 app/oss 两个 flavor 都可编译），
    用清洗后的树创建无父提交的快照，以确定性时间戳强推 refs/heads/own，不发布本地 Git 历史。
  - 严禁绕过本脚本直接 `git push origin own`：本地与远程历史不同，非快进会被拒（防泄露保护），
    强推则会把专有历史重新公开。
  - 剥离清单改动必须与 AGENTS.md 同节同步。
  - 推送成功后自动把本地完整私有历史推送到私有备份仓 private（CCSSNE/legadoC-private，快进）。

剥离清单（相对仓库根）:
  app/src/app                                                  专有插件源码（百度TTS引擎/so/flavor manifest/引导实现）
  app/src/main/java/com/baidu                                  百度SDK JNI契约层（迁移前旧路径）
  app/src/main/java/io/legado/app/help/bdtts                   百度TTS引擎层（迁移前旧路径）
  app/src/main/jniLibs                                         百度引擎动态库（迁移前旧路径）
  app/src/main/java/io/legado/app/service/BdReadAloudService.kt        （迁移前旧路径）
  app/src/main/java/io/legado/app/ui/book/read/config/BdEngineManageActivity.kt （迁移前旧路径）
  signing                                                              公开版 release 签名密钥（公开克隆缺文件时回退 SDK debug，不影响外部编译）

用法:
  .\publish-oss-source.ps1 [-DryRun]     # DryRun 只做克隆/剥离/校验/预览，不推送
#>
param(
  [switch]$DryRun
)
$ErrorActionPreference = 'Continue'
$OutputEncoding = [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
$own = $PSScriptRoot
$remoteName = 'origin'
$branch = 'own'
$privateRemote = 'private'
$backupForkUrl = 'https://github.com/legado-backup/legado-c.git'

$stripPaths = @(
  'app/src/app',
  'app/src/main/java/com/baidu',
  'app/src/main/java/io/legado/app/help/bdtts',
  'app/src/main/jniLibs',
  'app/src/main/java/io/legado/app/service/BdReadAloudService.kt',
  'app/src/main/java/io/legado/app/ui/book/read/config/BdEngineManageActivity.kt',
  'signing'
)

$localSha = git -C $own rev-parse $branch
if ($LASTEXITCODE -ne 0) { throw "本地分支 $branch 不存在" }
Write-Output "本地 own（完整私有历史）: $localSha，提交数 $((git -C $own rev-list --count $localSha))"

# 1) 临时克隆并固定到发布开始时的本地分支头
$tmp = Join-Path ([IO.Path]::GetTempPath()) ("legado-clean-" + [guid]::NewGuid().ToString('N').Substring(0, 8))
try {
  git clone --quiet $own $tmp
  if ($LASTEXITCODE -ne 0) { throw '临时克隆失败' }

  Push-Location $tmp
  try {
    git checkout --quiet --detach $localSha
    if ($LASTEXITCODE -ne 0) { throw '检出本地分支头失败' }

    # 2) 从索引和工作树剥离专有路径
    git rm -r -f --ignore-unmatch -- $stripPaths
    if ($LASTEXITCODE -ne 0) { throw '剥离专有路径失败' }

    # 3) 校验快照索引：剥离清单必须为零命中
    foreach ($p in $stripPaths) {
      $hits = git ls-files -- $p
      if ($LASTEXITCODE -ne 0) { throw "剥离校验失败：无法检查 $p" }
      if ($hits) { throw "剥离校验失败：$p 在快照中仍有文件" }
    }

    # 4) 注入空壳插件引导，创建无父提交的快照
    $stubSrc = Join-Path $tmp 'app/src/oss/java/io/legado/app/plugin/AppPlugins.kt'
    $stubDir = Join-Path $tmp 'app/src/app/java/io/legado/app/plugin'
    if (-not (Test-Path $stubSrc)) { throw '清洗树中缺少 src/oss 空壳 AppPlugins，无法注入' }
    New-Item -ItemType Directory -Path $stubDir -Force | Out-Null
    Copy-Item $stubSrc (Join-Path $stubDir 'AppPlugins.kt') -Force
    git add -f -- 'app/src/app/java/io/legado/app/plugin/AppPlugins.kt'
    if ($LASTEXITCODE -ne 0) { throw '空壳引导加入索引失败' }
    $cleanTree = git write-tree
    if ($LASTEXITCODE -ne 0) { throw '快照树创建失败' }
    $env:GIT_AUTHOR_DATE = '2026-08-30T00:00:00+0000'
    $env:GIT_COMMITTER_DATE = '2026-08-30T00:00:00+0000'
    $cleanSha = git commit-tree $cleanTree -m '开源发布：更新代码快照'
    if ($LASTEXITCODE -ne 0) { throw '快照提交创建失败' }
    Remove-Item Env:GIT_AUTHOR_DATE -ErrorAction SilentlyContinue
    Remove-Item Env:GIT_COMMITTER_DATE -ErrorAction SilentlyContinue

    $cleanCount = git rev-list --count $cleanSha
    if ($LASTEXITCODE -ne 0 -or $cleanCount -ne 1) { throw '快照历史校验失败：提交数不为 1' }
    Write-Output "清洗快照: $cleanSha，提交数 $cleanCount"

    if ($DryRun) {
      Write-Output '--- DryRun：清洗快照 ---'
      git log --oneline -1 $cleanSha
      Write-Output '--- DryRun：快照顶层内容 ---'
      git ls-tree --name-only $cleanSha
      return
    }

    # 5) 从临时克隆推送（清洗对象只在临时克隆；远端URL取自主仓库，凭据走全局凭据管理器）
    $originUrl = git -C $own remote get-url $remoteName
    if ($LASTEXITCODE -ne 0) { throw '获取公开仓库地址失败' }
    $originPushOut = git push --force $originUrl ("{0}:refs/heads/{1}" -f $cleanSha, $branch) 2>&1 | Out-String
    if ($LASTEXITCODE -ne 0) { throw "清洗镜像推送失败: $originPushOut" }
    Write-Output $originPushOut
    git -C $own fetch $remoteName --quiet 2>&1 | Out-Null
    Write-Output "已强推公开镜像：origin/$branch = $cleanSha"
    git -C $own log "refs/remotes/$remoteName/$branch" --oneline -5 2>&1 | Out-Null

    # 6) 私有备份仓同步（完整私有历史含专有代码；正常为快进）
    git -C $own remote get-url $privateRemote *> $null
    if ($LASTEXITCODE -ne 0) {
      Write-Output "[警告] 未配置私有备份 remote '$privateRemote'，跳过备份推送"
    } else {
      $privatePushOut = git -C $own push $privateRemote ("{0}:refs/heads/{1}" -f $localSha, $branch) 2>&1 | Out-String
      if ($LASTEXITCODE -ne 0) { throw "私有备份推送失败: $privatePushOut" }
      Write-Output $privatePushOut
      Write-Output "已同步私有备份：private/own = $localSha（完整历史）"
    }

    # 7) 公开备份fork同步（legado-backup/legado-c，与公开镜像同一个快照）
    $backupPushOut = git push --force $backupForkUrl ("{0}:refs/heads/{1}" -f $cleanSha, $branch) 2>&1 | Out-String
    if ($LASTEXITCODE -ne 0) { throw "公开备份fork推送失败: $backupPushOut" }
    Write-Output $backupPushOut
    Write-Output "已同步公开备份fork：legado-backup/legado-c own = $cleanSha"
  } finally { Pop-Location }
} finally {
  if (Test-Path $tmp) { Remove-Item -Recurse -Force $tmp }
}
