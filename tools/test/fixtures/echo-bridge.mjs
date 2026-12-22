let input = '';
for await (const chunk of process.stdin) input += chunk;
const line = input.replace(/\r?\n$/, '');
let parsed = null;
try {
  parsed = JSON.parse(line.slice('/aidstudio define '.length));
} catch {
  parsed = null;
}
process.stdout.write(`${JSON.stringify({
  characters: line.length,
  prefixOk: line.startsWith('/aidstudio define '),
  newlineTerminated: input.endsWith('\n'),
  jsonId: parsed ? parsed.id : null,
  jsonChars: parsed ? JSON.stringify(parsed).length : 0,
  argCount: process.argv.length - 2,
})}\n`);
