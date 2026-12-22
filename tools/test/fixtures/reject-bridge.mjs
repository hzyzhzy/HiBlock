for await (const chunk of process.stdin) void chunk;
process.stderr.write('fixture-bridge-rejected\n');
process.exit(7);
