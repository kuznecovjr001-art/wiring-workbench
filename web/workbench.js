'use strict';

const get = id => document.getElementById(id);
const {title, revision, rows} = JSON.parse(get('dataset').textContent);
const key = 'wiring-workbench:' + revision;
const columns = [...document.querySelectorAll('thead th')].map(th => th.textContent);
const locations = [...new Set(rows.flatMap(row => [row.from_place, row.to_place]).filter(Boolean))].sort();
const rowById = new Map(rows.map(row => [row.id, row]));
const status = message => { get('status').textContent = message; };
const select = get('panel');
let panels = [{number:'Demo', records:[], notes:[]}];
try {
    const saved = localStorage.getItem(key);
    if (saved) {
        const stored = JSON.parse(saved);
        if (Array.isArray(stored) && stored.length) panels = stored;
    }
} catch (error) {
    status('Browser storage is unavailable. Use Save work to keep a copy.');
}
let index = 0;
let limit = 50;
let undo;

function store(next, message) {
    panels = next;
    try {
        localStorage.setItem(key, JSON.stringify(panels));
        status(message);
    } catch (error) {
        status('Browser storage is unavailable. Save a JSON copy before closing this tab.');
    }
}
function panel() { return panels[index]; }
function update(next, message) {
    store(panels.map((previous, i) => i === index ? next : previous), message);
}
function options(control, choices) {
    control.replaceChildren(...choices.map(([value, name]) => new Option(name, value)));
}
function renderPanel() {
    options(select, panels.map((item, i) => [i, item.number]));
    select.value = String(index);
    get('location-text').value = new Map(panel().notes).get(get('location').value) ?? '';
    renderRows();
}
function textCell(tr, text) {
    const cell = tr.insertCell();
    cell.textContent = text;
    return cell;
}
function address(row, side) {
    return [row[side + '_point'], row[side + '_pin']].filter(Boolean).join(' : ');
}
function rowControl(cell, name, field, value, maxLength) {
    const input = document.createElement('input');
    input.type = 'text';
    if (field === 'length') input.inputMode = 'decimal';
    input.setAttribute('aria-label', name);
    input.dataset.field = field;
    input.maxLength = maxLength;
    input.value = value;
    cell.append(input);
}
function showRow(row, record) {
    const tr = document.createElement('tr');
    tr.dataset.row = row.id;
    textCell(tr, row.core || row.cable);
    textCell(tr, address(row, 'from'));
    textCell(tr, address(row, 'to'));
    const marks = textCell(tr, '');
    const allowed = Workbench.operations(row);
    if (!allowed.length) marks.textContent = 'Review';
    for (const operation of allowed) {
        const label = document.createElement('label');
        const input = document.createElement('input');
        input.type = 'checkbox';
        input.dataset.field = operation;
        input.setAttribute('aria-label', operation + ' · ' + (row.core || row.cable));
        input.checked = record.marks.includes(operation);
        label.append(input, operation);
        marks.append(label);
    }
    rowControl(tr.insertCell(), 'Measured length for ' + (row.core || row.cable), 'length', record.length, 32);
    rowControl(tr.insertCell(), 'Note for ' + (row.core || row.cable), 'note', record.note, 4096);
    [...tr.cells].forEach((cell, index) => { cell.dataset.label = columns[index]; });
    return tr;
}
function renderRows() {
    const records = new Map(panel().records.map(record => [record.id, record]));
    const filter = get('filter').value;
    const search = Workbench.searchTerm(get('query').value);
    let done = 0;
    let total = 0;
    let shown = 0;
    let matched = 0;
    const fragment = document.createDocumentFragment();
    for (const row of rows) {
        const record = records.get(row.id) ?? {marks:[], length:'', note:''};
        const remaining = Workbench.operations(row).length - record.marks.length;
        done += record.marks.length;
        total += Workbench.operations(row).length;
        if (filter === 'notes' && !record.note || filter === 'remaining' && remaining === 0) continue;
        if (!Workbench.matchesRow(row, record.note, search)) continue;
        matched++;
        if (shown++ < limit) fragment.append(showRow(row,record));
    }
    get('rows').replaceChildren(fragment);
    get('progress').textContent = Workbench.progressText(done, total, matched);
    get('empty').hidden = matched !== 0;
    get('more').hidden = matched <= limit;
    get('undo').disabled = !undo;
}
function download(name, content, mime) {
    const url = URL.createObjectURL(new Blob([content], {type:mime}));
    const link = document.createElement('a');
    link.download = name;
    link.href = url;
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
}
function mutate(input) {
    const row = rowById.get(input.closest('[data-row]')?.dataset.row);
    if (!row || !input.dataset.field) return;
    const previous = panel().records.find(record => record.id === row.id) ?? {marks:[], length:'', note:''};
    const field = input.dataset.field;
    const changed = {...previous};
    if (input.type === 'checkbox') {
        changed.marks = input.checked ? [...previous.marks,field] : previous.marks.filter(mark => mark !== field);
    } else {
        changed[field] = input.value;
    }
    try {
        const next = Workbench.replaceRecord(panel(),row,changed);
        if (input.type === 'checkbox') undo = {row, previous};
        update(next,'Work saved.');
        // Text changes fire on blur, before a tap reaches its next target.
        // Replacing the whole table here would discard that tap and keyboard focus.
        if (input.type === 'checkbox') {
            renderRows();
        } else {
            input.value = next.records.find(item => item.id === row.id)?.[field] ?? '';
            if (field === 'note' && ((get('filter').value === 'notes' && !input.value) ||
                !Workbench.matchesRow(row, input.value, Workbench.searchTerm(get('query').value)))) {
                renderRows();
            }
        }
    } catch (error) {
        status(error.message);
        input.focus();
    }
}

get('table-name').textContent = title;
options(get('location'),locations.map(location => [location, location]));
if (!locations.length) get('location-note').querySelector('button').disabled = true;
renderPanel();
get('rows').addEventListener('change',event => mutate(event.target));
select.addEventListener('change',() => {
    index = Number(select.value);
    undo = null;
    renderPanel();
});
get('undo').addEventListener('click',() => {
    if (!undo) return;
    const {row,previous} = undo;
    undo = null;
    const latest = panel().records.find(record => record.id === row.id) ?? previous;
    update(Workbench.replaceRecord(panel(),row,{...latest,marks:previous.marks}),'Mark undone.');
    renderRows();
});
get('new-panel').addEventListener('submit',event => {
    event.preventDefault();
    try {
        const number = Workbench.checkedPanelNumber(get('number').value);
        const existing = panels.findIndex(item => item.number.toLowerCase() === number.toLowerCase());
        if (existing >= 0) {
            index = existing;
            status('Opened the existing panel.');
        } else {
            index = panels.length;
            store([...panels,{number,records:[],notes:[]}],'New panel created.');
        }
        undo = null;
        get('number').value = '';
        renderPanel();
    } catch (error) {
        status(error.message);
    }
});
get('location').addEventListener('change',renderPanel);
get('location-note').addEventListener('submit',event => {
    event.preventDefault();
    const location = get('location').value;
    if (!locations.includes(location)) return;
    const notes = new Map(panel().notes);
    const note = Workbench.checkedNote(get('location-text').value);
    if (note) notes.set(location,note); else notes.delete(location);
    update({...panel(),notes:[...notes]},'Location note saved.');
});
get('backup').addEventListener('click',() => {
    download('wiring-work.json', JSON.stringify({format:Workbench.format,revision,panel:panel()}),'application/json');
});
get('restore').addEventListener('change',async event => {
    const file = event.target.files[0];
    if (!file) return;
    try {
        if (file.size > 8 * 1024 * 1024) throw new Error('The work copy exceeds 8 MB.');
        const imported = Workbench.restore(await file.text(),revision,rows);
        const base = imported.number;
        let copy = 2;
        while (panels.some(item => item.number.toLowerCase() === imported.number.toLowerCase())) {
            const suffix = ' copy ' + copy++;
            imported.number = base.slice(0,48 - suffix.length) + suffix;
        }
        index = panels.length;
        undo = null;
        store([...panels,imported],'Opened work as a separate panel.');
        renderPanel();
    } catch (error) {
        status(error.message);
    } finally {
        event.target.value = '';
    }
});
get('export').addEventListener('click',() => {
    const report = [['Panel','Row key','Conductor','From','To','Measured length, m','Note']];
    for (const record of panel().records.filter(item => item.length || item.note)) {
        const row = rowById.get(record.id);
        if (row) report.push([panel().number,row.id,row.core || row.cable,address(row,'from'),address(row,'to'),record.length,record.note]);
    }
    for (const [location,note] of panel().notes) report.push([panel().number,'','',location,'','',note]);
    download('wiring-measurements.csv',report.map(line => line.map(Workbench.reportCell).join(',')).join('\r\n'),'text/csv');
});
for (const id of ['query','filter']) get(id).addEventListener('input',() => { limit = 50; renderRows(); });
get('more').addEventListener('click',() => { limit += 50; renderRows(); });
