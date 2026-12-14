const test = require('node:test');
const assert = require('node:assert/strict');
const model = require('./workbench-model.js');

const rows = [{id:'R-1',kind:'normal',from_point:'J1',to_point:'TB1',from_place:'Door'}];
const panel = {number:'101', records:[], notes:[]};

test('wiring ends and spare sleeves are independent operations', () => {
    assert.deepEqual(model.operations(rows[0]), ['A', 'B']);
    assert.deepEqual(model.operations({kind:'reserve'}), ['Sleeve']);
    assert.deepEqual(model.operations({kind:'open',from_point:'J1',to_point:'OPEN'}), ['A', 'Sleeve']);
    assert.deepEqual(model.operations({kind:'unrecognized',from_point:'J1'}), []);
});

test('record updates preserve existing panel work and validate measurement input', () => {
    const saved = model.replaceRecord(panel, rows[0], {marks:['A'], length:'1,25', note:'Example'});
    assert.deepEqual(saved.records,[{id:'R-1',marks:['A'],length:'1.25',note:'Example'}]);
    assert.deepEqual(panel.records, []);
    assert.throws(() => model.checkedLength('3..8'), /up to three/);
    assert.throws(() => model.replaceRecord(panel, rows[0], {marks:['Sleeve']}), /operation/);
});

test('a backup preserves marks and notes on the right revision', () => {
    const payload = JSON.stringify({format:'wiring-workbench-browser-v1',revision:'sample-a',panel:{
        number:'101', records:[{id:'R-1',marks:['B'],length:'1.5',note:'A note'}], notes:[['Door','Check connector']]
    }});
    assert.equal(model.restore(payload, 'sample-a', rows).records[0].marks[0], 'B');
    assert.throws(() => model.restore(payload, 'sample-b', rows), /revision/);
    assert.throws(() => model.restore(payload, 'sample-a', []), /unknown row/);
});

test('exported spreadsheet cells quote delimiters and protect formula-like notes', () => {
    assert.equal(model.reportCell('A,B'), '"A,B"');
    assert.equal(model.reportCell('=2+2'), '"\'=2+2"');
});

test('contact search accepts display spacing and does not match adjacent pins', () => {
    const row = {...rows[0], from_pin: '1', to_pin: '3', core: 'W-101'};
    const contact = model.searchTerm(' j1 : 1 ');
    assert.ok(model.matchesRow(row, '', contact));
    assert.ok(model.matchesRow(row, '', model.searchTerm('TB1:3')));
    assert.equal(model.matchesRow({...row, from_pin: '10'}, '', contact), false);
    assert.equal(model.matchesRow({...row, from_point: 'J11'}, '', contact), false);
    assert.ok(model.matchesRow(row, '', 'w-10'));
    assert.ok(model.matchesRow(row, 'Check this contact', 'check'));
});

test('progress separates total operations from the filtered row count', () => {
    assert.equal(model.progressText(1, 13, 1), '1 of 13 operations complete · 1 row');
    assert.equal(model.progressText(0, 1, 0), '0 of 1 operation complete · 0 rows');
});
