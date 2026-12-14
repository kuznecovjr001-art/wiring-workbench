'use strict';

const Workbench = (() => {
    const format = 'wiring-workbench-browser-v1';
    const kinds = new Set(['normal', 'pe', 'screen', 'reserve', 'open']);

    function operations(row) {
        if (!kinds.has(row.kind)) return [];
        const addressed = point => point && !/^(?:OPEN|RESERVE|РЕЗЕРВ|ОТКР|[-—–])$/i.test(point.trim());
        const ends = [];
        if (row.kind !== 'reserve' && addressed(row.from_point)) ends.push('A');
        if (row.kind !== 'reserve' && addressed(row.to_point)) ends.push('B');
        if (row.kind === 'open' || row.kind === 'reserve' || (row.kind === 'screen' && ends.length < 2)) ends.push('Sleeve');
        return ends;
    }

    function checkedLength(value = '') {
        const length = value.trim().replace(',', '.');
        if (!length) return '';
        if (!/^\d+(?:\.\d{1,3})?$/.test(length) || !Number.isFinite(Number(length)) || Number(length) <= 0) {
            throw new Error('Enter a length above zero with up to three decimal places.');
        }
        return length;
    }

    function checkedNote(value = '') {
        if (typeof value !== 'string' || value.length > 4096) throw new Error('Use a note of up to 4,096 characters.');
        return value;
    }

    function checkedPanelNumber(value) {
        const number = value.trim();
        if (!/^[\p{L}\p{N}][\p{L}\p{N} ./_-]{0,47}$/u.test(number)) {
            throw new Error('Enter a panel number of 1–48 letters, digits, spaces, or ./_-.');
        }
        return number;
    }

    function checkedRecord(row, input) {
        const allowed = operations(row);
        const marks = input.marks ?? [];
        if (!Array.isArray(marks) || marks.some(mark => !allowed.includes(mark)) || marks.length !== new Set(marks).size) {
            throw new Error('The saved mark does not match an operation on this row.');
        }
        return {id: row.id, marks, length: checkedLength(input.length), note: checkedNote(input.note)};
    }

    function replaceRecord(panel, row, input) {
        const record = checkedRecord(row, input);
        const records = panel.records.filter(previous => previous.id !== row.id);
        if (record.marks.length || record.length || record.note) records.push(record);
        return {...panel, records};
    }

    function restore(serialized, revision, rows) {
        const backup = JSON.parse(serialized);
        if (backup?.format !== format || backup.revision !== revision) {
            throw new Error('Choose a browser work copy for this exact table revision.');
        }
        const {number, records, notes} = backup.panel ?? {};
        if (typeof number !== 'string' || !Array.isArray(records) || !Array.isArray(notes)) {
            throw new Error('Invalid panel data in the work copy.');
        }
        const rowIndex = new Map(rows.map(row => [row.id, row]));
        const locationIndex = new Set(rows.flatMap(row => [row.from_place, row.to_place]).filter(Boolean));
        const seen = new Set();
        const restored = records.map(record => {
            const row = rowIndex.get(record?.id);
            if (!row || seen.has(row.id)) throw new Error('A work copy includes a duplicate or unknown row.');
            seen.add(row.id);
            return checkedRecord(row, record);
        });
        const restoredNotes = new Map();
        for (const [location, note] of notes) {
            if (!locationIndex.has(location) || restoredNotes.has(location)) throw new Error('Unknown or duplicate location note.');
            restoredNotes.set(location, checkedNote(note));
        }
        return {number: checkedPanelNumber(number), records: restored, notes: [...restoredNotes]};
    }

    function searchTerm(value) {
        return String(value ?? '').trim().toLowerCase().replace(/\s*:\s*/g, ':');
    }

    function matchesRow(row, note, query) {
        if (!query) return true;
        const endpoints = ['from', 'to'].map(side =>
            searchTerm([row[side + '_point'], row[side + '_pin']].filter(Boolean).join(':')));
        // A complete contact query must not confuse J1:1 with J1:10 or J11:1.
        if (/^[^:\s]+:[^:\s]+$/.test(query)) return endpoints.includes(query);
        return [...endpoints, row.core, row.cable, row.harness, row.from_place, row.to_place, note]
            .some(value => searchTerm(value).includes(query));
    }

    function progressText(done, total, matches) {
        const operations = total === 1 ? 'operation' : 'operations';
        const rows = matches === 1 ? 'row' : 'rows';
        return `${done} of ${total} ${operations} complete · ${matches} ${rows}`;
    }

    function reportCell(value) {
        let text = String(value ?? '');
        if (/^[\t\r\n]|^\s*[=+@-]/.test(text)) text = "'" + text;
        return '"' + text.replaceAll('"', '""') + '"';
    }

    return {format, operations, checkedLength, checkedNote, checkedPanelNumber, replaceRecord, restore, reportCell,
            searchTerm, matchesRow, progressText};
})();

if (typeof module !== 'undefined') module.exports = Workbench;
