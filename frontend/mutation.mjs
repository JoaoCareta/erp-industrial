// Stryker por pacote (ADR 0007): cada pacote com `src/domain` é medido sozinho e reprova abaixo do piso de 90%
// (`thresholds.break` do stryker.config.json), como o Pitest por módulo. `npm run mutation -- costs sales` mede só
// os pacotes citados. O relatório de cada pacote fica em reports/mutation/<pacote>.{html,json}.
import { spawnSync } from "node:child_process";
import { existsSync, readdirSync, renameSync } from "node:fs";

const chosen = process.argv.slice(2);
const packages = readdirSync("packages").filter(
  (name) => existsSync(`packages/${name}/src/domain`) && (chosen.length === 0 || chosen.includes(name)),
);
// Pelo shell, porque o stryker de node_modules/.bin é um .cmd no Windows; as aspas impedem o shell de expandir o glob.
const failed = packages.filter((name) => {
  const run = spawnSync(`stryker run --mutate "packages/${name}/src/domain/**/*.ts"`, {
    stdio: "inherit",
    shell: true,
  });
  for (const extension of ["html", "json"]) {
    const report = `../reports/mutation/ui.${extension}`;
    if (existsSync(report)) renameSync(report, `../reports/mutation/${name}.${extension}`);
  }
  return run.status !== 0;
});
if (failed.length > 0) {
  console.error(`Stryker abaixo do piso ou com erro: ${failed.join(", ")}`);
  process.exit(1);
}
