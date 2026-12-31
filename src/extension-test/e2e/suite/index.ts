import * as fs from 'fs';
import * as path from 'path';
import Mocha = require('mocha');

export async function run(): Promise<void> {
  // Create the mocha test
  const mocha = new Mocha({
    ui: 'tdd',
    timeout: 160000,
    reporter: 'mocha-multi-reporters',
    reporterOptions: {
      reporterEnabled: 'mocha-junit-reporter, spec',
      mochaJunitReporterReporterOptions: {
        mochaFile: 'junit/test-results.xml',
      },
    },
  });

  const filtersRaw = process.env.CALVA_E2E_SUITE_FILTER ?? '';
  const filters = filtersRaw
    .split(',')
    .map((token) => token.trim())
    .filter((token) => token.length > 0);
  const files = fs.readdirSync(__dirname).filter((file) => file.endsWith('-test.js'));
  const filteredFiles =
    filters.length === 0
      ? files
      : files.filter((filePath) =>
          filters.some((filterToken) => filePath.toLowerCase().includes(filterToken.toLowerCase()))
        );

  filteredFiles.forEach((f) => mocha.addFile(path.resolve(__dirname, f)));

  console.log('E2E suites selected:', filteredFiles);

  return new Promise((resolve, reject) => {
    try {
      // Run the mocha test
      mocha.run((failures) => {
        if (failures > 0) {
          reject(new Error(`${failures} tests failed.`));
        } else {
          resolve();
        }
      });
    } catch (err) {
      reject(err);
    }
  });
}
