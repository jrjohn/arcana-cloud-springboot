// The audit pages show text that users chose. It must appear as text and never become HTML.
// Run: node --test plugins/arcana-audit-plugin/src/test/js/audit.test.mjs
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const script = readFileSync(new URL('../../main/resources/web/js/audit.js', import.meta.url), 'utf8');
const MARKUP = `"'><img src=x>&`;

/** Loads the shipped script in an empty page whose server answers with `data`. */
function load(data) {
    const requests = [];
    const page = vm.createContext({
        console: { error() {} },
        document: { addEventListener() {} },
        fetch: async url => {
            requests.push(url);
            return { json: async () => ({ success: true, data }) };
        },
    });
    page.window = page;
    vm.runInContext(script, page);
    return { audit: page.ArcanaAudit, requests };
}

const entry = {
    timestamp: '2026-01-02T03:04:05Z', action: 'USER_LOGIN', entityType: 'USER',
    username: 'alice', result: 'SUCCESS', details: 'signed in',
};

test('the log table shows ordinary entries', async () => {
    const container = {};
    await load([entry]).audit.renderLogTable(container);
    for (const text of ['USER_LOGIN', '<td>USER</td>', '<td>alice</td>', 'audit-result success', '<td>signed in</td>']) {
        assert.ok(container.innerHTML.includes(text), text);
    }
});

for (const field of ['timestamp', 'action', 'entityType', 'username', 'result', 'details']) {
    test(`the log table shows markup in "${field}" as text`, async () => {
        const container = {};
        await load([{ ...entry, [field]: MARKUP }]).audit.renderLogTable(container);
        assert.ok(container.innerHTML.includes('<table'), container.innerHTML);
        assert.ok(!container.innerHTML.includes('<img'), container.innerHTML);
        if (field !== 'timestamp') {
            assert.ok(container.innerHTML.includes('&quot;&#39;&gt;&lt;img src=x&gt;&amp;'), container.innerHTML);
        }
    });
}

test('the summary shows markup as text', async () => {
    const container = {};
    const stats = { todayCount: MARKUP, thisWeekCount: MARKUP, thisMonthCount: MARKUP, totalCount: 7 };
    await load(stats).audit.renderSummaryWidget(container);
    assert.ok(container.innerHTML.includes('>7</div>'));
    assert.ok(!container.innerHTML.includes('<img'), container.innerHTML);
});

test('an entity id stays one part of the address', async () => {
    const { audit, requests } = load([]);
    await audit.getEntityHistory('USER', '../../users?x=1');
    assert.ok(requests[0].endsWith('/entities/USER/..%2F..%2Fusers%3Fx%3D1'), requests[0]);
});
