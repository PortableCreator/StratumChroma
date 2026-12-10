// The memory steps of #160's gate 1, again for gate 3 (#164): runs the packaged app with --auto, and at each
// step prints the private MB of its process tree, then the JVM's heap_info (and the class histogram with
// HISTO=1). Windows only (PowerShell's Win32_Process).
//   node java/chroma-app/measure-memory.cjs <StratumChroma.exe> <jcmd.exe> <A> <B> <C>
const { spawn, execSync } = require('child_process')
const readline = require('readline')
const [exe, jcmd, ...imgs] = process.argv.slice(2)
const priv = (root) => {
  const ps = `$all = Get-CimInstance Win32_Process; $ids = @(${root}); $added = $true; while ($added) { $added = $false; foreach ($p in $all) { if ($ids -notcontains $p.ProcessId -and $ids -contains $p.ParentProcessId) { $ids += $p.ProcessId; $added = $true } } }; ($all | Where-Object { $ids -contains $_.ProcessId } | Measure-Object -Property PrivatePageCount -Sum).Sum / 1MB`
  return Math.round(Number(execSync(`powershell -NoProfile -Command "${ps.replace(/"/g, '\\"')}"`, { encoding: 'utf8' }).trim()))
}
const app = spawn(exe, ['--auto', ...imgs], { stdio: ['pipe', 'pipe', 'inherit'] })
readline.createInterface({ input: app.stdout }).on('line', async (line) => {
  if (!line.startsWith('STEP ')) return
  // Past the idle full GC (1.5 s) and the heap's shrink.
  await new Promise((r) => setTimeout(r, 6000))
  const pid = (line.match(/pid=(\d+)/) || [])[1]
  console.log(`== ${line.slice(5)}\n   private ${priv(app.pid)} MB`)
  const run = (cmd, from, to) => {
    try {
      const out = execSync(`"${jcmd}" ${pid} ${cmd}`, { encoding: 'utf8', maxBuffer: 1 << 26 }).split(/\r?\n/)
      console.log(out.slice(from, to).map((l) => '   ' + l).join('\n'))
    } catch { console.log(`   ${cmd} failed`) }
  }
  if (jcmd) run('GC.heap_info', 1, 12)
  if (jcmd && process.env.HISTO) run('GC.class_histogram', 1, 12)
  // With -XX:NativeMemoryTracking=summary in the app's .cfg: the JVM's own split of committed memory.
  if (jcmd && process.env.NMT) run('VM.native_memory summary scale=MB', 0, 60)
  app.stdin.write('\n')
})
app.on('exit', (c) => console.log(`exit ${c}`))
