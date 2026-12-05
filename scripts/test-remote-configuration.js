const assert = require('node:assert/strict');
const { remoteConfiguration } = require('../dist/main/main/remoteConfiguration');
const result = remoteConfiguration([{ id: 'work', name: 'Work', enabled: true, activeDays: ['mon'], startTime: '09:00', endTime: '17:00', arbitraryPrivateField: 'secret' }], { extendOptions: [2, 5], preponeOptions: [1], openaiApiKey: 'secret', otherSecret: 'secret' });
assert.equal(result.schedules[0].name, 'Work');
assert.deepEqual(result.settings, { extendOptions: [2, 5], preponeOptions: [1] });
assert.equal(JSON.stringify(result).includes('secret'), false);
console.log('Remote configuration excludes unrelated settings and schedule fields.');
