const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {test} = require('node:test');

const resources = path.join(__dirname, '../../main/resources');

// 北京时间 11 月 2 日凌晨，UTC 仍是 11 月 1 日。
class BeijingDate extends Date {
    constructor() { super('2026-11-01T16:30:00Z'); }
    getFullYear() { return 2026; }
    getMonth() { return 10; }
    getDate() { return 2; }
}

function setup(page) {
    const events = {}, fields = {}, requests = [], reloads = [];
    const element = id => fields[id] || (fields[id] = {
        value: '', focus() {}, addEventListener(type, callback) { events[id + ':' + type] = callback; }
    });
    const $ = () => ({focus() {}, click() {}});
    $.ajax = options => requests.push({url: options.url, data: JSON.parse(options.data)});
    const table = {
        render() { return {reload(options) { reloads.push(options); }}; },
        on(name, callback) { events[name] = callback; }, reload() {}
    };
    const context = vm.createContext({
        $, Date: BeijingDate, console: {log() {}, error() {}},
        document: {getElementById: element, addEventListener(type, callback) { events[type] = callback; }},
        fetch(url, options) {
            requests.push({url, data: JSON.parse(options.body)});
            return Promise.resolve({ok: true});
        },
        toastr: {success() {}, error() {}},
        layer: {confirm(message, callback) { callback(1); }, msg() {}, alert() {}},
        layui: {
            table, form: {on(name, callback) { events[name] = callback; }}, laydate: {render() {}},
            use(names, callback) { callback(); }
        }
    });
    const html = fs.readFileSync(path.join(resources, 'templates/clck/pcstorage', page), 'utf8');
    for (const [, attrs, body] of html.matchAll(/<script\b([^>]*)>([\s\S]*?)<\/script>/g)) {
        if (attrs.includes('shipment-operation-date.js')) {
            vm.runInContext(fs.readFileSync(path.join(resources, 'static/js/shipment-operation-date.js'), 'utf8'), context);
        } else if (!attrs.includes('src=') && !attrs.includes('text/html')) {
            vm.runInContext(body, context);
        }
    }
    return {events, element, requests, reloads};
}

for (const [page, form, url] of [
    ['shipment-in.html', 'stockInForm', '/shipment/updateOperationType'],
    ['shipment-out.html', 'stockOutForm', '/shipment/stockOut'],
    ['shipment-return.html', 'stockOutForm', '/shipment/returnPC']
]) {
    test(page + ' submits chosen date and uses local today for defaults, reset and blank input', async () => {
        const {events, element, requests} = setup(page);
        events.DOMContentLoaded();
        assert.equal(element('date').value, '2026-11-02');
        element('date').value = '2026-10-31';
        element('uniqueIdentifier').value = '260915-151';
        element('area').value = 'C10区';
        events[form + ':submit']({preventDefault() {}});
        assert.equal(requests[0].url, url);
        assert.equal(requests[0].data.date, '2026-10-31');
        if (page === 'shipment-in.html') assert.equal(requests[0].data.placementArea, 'C10区');
        await new Promise(resolve => setImmediate(resolve));
        assert.equal(element('date').value, '2026-11-02');
        element('date').value = '';
        events[form + ':submit']({preventDefault() {}});
        assert.equal(requests[1].data.date, '2026-11-02');
        await new Promise(resolve => setImmediate(resolve));
    });
}

test('selected outbound and supplier return keep server time independently of stock query date', async () => {
    const {events, element, requests, reloads} = setup('shipment-records-out.html');
    element('date').value = '2026-10-01';
    const data = {uniqueIdentifier: '260915-151', operationType: '入库'};
    events['tool(recordTableFilter)']({event: 'outK', data});
    events['tool(recordTableFilter)']({event: 'retH', data});
    assert.deepEqual(requests.map(request => [request.url, request.data.date]), [
        ['/shipment/stockOut', undefined], ['/shipment/tuiHuo', undefined]
    ]);
    const field = Object.fromEntries(['operationType', 'uniqueIdentifier', 'steelMill', 'steelGrade', 'tradeMode',
        'dimensions', 'purchaser', 'customer', 'furnaceNumber', 'supplierBatchNumber', 'placementArea',
        'deliveryPoint'].map(name => [name, '']));
    field.time = element('date').value;
    events['submit(data-search-btn)']({field});
    assert.equal(reloads[0].where.cutoffDate, '2026-10-01');
    assert.ok(requests.every(request => request.data.uniqueIdentifier === '260915-151'));
    await new Promise(resolve => setImmediate(resolve));
});
