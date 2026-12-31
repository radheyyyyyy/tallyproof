"""Makes the messy test cases: made-up but realistic reports and spreadsheets with the things real files have
(title rows, merged cells, total rows, dates, percent and currency formats, lakh and crore, dashes for zero,
quoted line breaks in CSV, a byte-order mark, formulas). Each case gets recipes.json (what a good AI would write)
and expect.json (the verdict every figure should get). Run: python3 tests/messy/make.py"""
import json, os, subprocess, shutil, datetime as dt
from decimal import Decimal as D, ROUND_HALF_UP
import openpyxl
from openpyxl.styles import Alignment

HERE = os.path.dirname(os.path.abspath(__file__))

def inr(n):  # 1234567 -> 12,34,567
    s = str(int(n)); neg = s.startswith('-'); s = s.lstrip('-')
    if len(s) <= 3: out = s
    else:
        head, tail = s[:-3], s[-3:]
        parts = []
        while len(head) > 2: parts.insert(0, head[-2:]); head = head[:-2]
        if head: parts.insert(0, head)
        out = ','.join(parts + [tail])
    return ('-' if neg else '') + out

def r(x, dp): return D(x).quantize(D(1).scaleb(-dp), rounding=ROUND_HALF_UP)

def case_dir(name):
    d = os.path.join(HERE, name); shutil.rmtree(d, ignore_errors=True); os.makedirs(d); return d

def write(d, recipes, expect):
    json.dump(recipes, open(os.path.join(d, 'recipes.json'), 'w'), indent=1, ensure_ascii=False)
    json.dump(expect, open(os.path.join(d, 'expect.json'), 'w'), indent=1, ensure_ascii=False)

def leaf(op, table, column=None, where=None):
    n = {"op": op, "table": table}
    if column: n["column"] = column
    if where: n["where"] = where
    return n

# ---------------------------------------------------------------- m1: an Indian trader's Excel file
def m1():
    d = case_dir('m1_india_sales')
    wb = openpyxl.Workbook(); ws = wb.active; ws.title = 'Sales'
    ws['A1'] = 'Sharma Traders - Sales FY 2025-26'; ws.merge_cells('A1:F1')
    ws.append([])
    ws.append(['Region', 'Month', 'Product', 'Units', 'Revenue (₹)', 'Discount'])
    months = [dt.date(2025, 4, 1), dt.date(2025, 5, 1), dt.date(2025, 6, 1)]
    rows = []
    import random; rnd = random.Random(7)
    for region in ['North', 'South']:
        for m in months:
            for prod in ['Rice', 'Wheat']:
                units = rnd.randint(300, 900)
                rev = units * rnd.randint(420, 980)
                disc = D(rnd.choice([5, 6, 7.5, 8, 10])) / 100
                rows.append([region, m, prod, units, rev, disc])
    rows[3][5] = '-'                     # someone typed a dash for "no discount"
    start = 4
    for i, row in enumerate(rows):
        ws.append(row)
        rr = start + i
        ws.cell(rr, 2).number_format = 'mmm-yy'
        ws.cell(rr, 5).number_format = '[$₹-4009] #,##,##0'
        if row[5] != '-': ws.cell(rr, 6).number_format = '0.0%'
    end = start + len(rows) - 1
    # merge the Region cells, the way people lay out reports
    ws.merge_cells(f'A{start}:A{start+5}'); ws.merge_cells(f'A{start+6}:A{end}')
    for row in rows[1:6] + rows[7:]: pass
    tot_u = sum(x[3] for x in rows); tot_r = sum(x[4] for x in rows)
    ws.append(['Total', None, None, tot_u, tot_r, None])
    ws.cell(end + 1, 5).number_format = '[$₹-4009] #,##,##0'
    t = wb.create_sheet('Targets'); t.append(['Region', 'Target (₹)']); t.append(['North', 2400000]); t.append(['South', 2600000])
    n = wb.create_sheet('Notes'); n['A1'] = 'Figures exclude GST.'
    wb.save(os.path.join(d, 'sales.xlsx'))

    north = sum(x[4] for x in rows if x[0] == 'North'); south = sum(x[4] for x in rows if x[0] == 'South')
    discs = [x[5] for x in rows if x[5] != '-']
    avg_disc = sum(discs) / len(discs) * 100
    units_june = sum(x[3] for x in rows if x[1].month == 6)
    s_apr = sum(x[4] for x in rows if x[0] == 'South' and x[1].month == 4)
    s_jun = sum(x[4] for x in rows if x[0] == 'South' and x[1].month == 6)
    s_chg = (D(s_jun) - s_apr) / s_apr * 100
    word = 'rose' if s_chg > 0 else 'fell'
    gap = 2600000 - south
    lakh = r(D(tot_r) / 100000, 1)
    share = r(D(north) / tot_r * 100, 1)
    floor_north = (north // 100000) * 100000
    report = f"""Sharma Traders: sales review for FY 2025-26, prepared on 15 May 2026.

Total revenue was ₹{inr(tot_r)}.

That is about ₹{lakh} lakh.

North brought in {share}% of revenue.

Average discount was {r(avg_disc, 1)}%.

Units sold in June 2025 came to {units_june:,}.

South revenue {word} {r(abs(s_chg), 1)}% from April to June.

South missed its target by Rs. {inr(gap + 15000)}.

North revenue was more than ₹{inr(floor_north)}.

The review meeting is at 10:30 on 2026-06-12.

Margins held between 10-12% across the quarter.
"""
    open(os.path.join(d, 'report.txt'), 'w').write(report)
    sales = 'sales'
    recipes = [
        {"find": "Total revenue was", "text": f"₹{inr(tot_r)}", "recipe": leaf("sum", sales, "revenue")},
        {"find": "That is about", "text": f"₹{lakh} lakh", "recipe": leaf("sum", sales, "revenue")},
        {"find": "North brought in", "text": f"{share}%", "recipe": {"op": "share", "part": leaf("sum", sales, "revenue", {"region": "North"}), "whole": leaf("sum", sales, "revenue")}},
        {"find": "Average discount", "text": f"{r(avg_disc, 1)}%", "recipe": leaf("avg", sales, "discount")},
        {"find": "Units sold in June", "text": f"{units_june:,}", "recipe": leaf("sum", sales, "units", {"month_month": "June", "month_year": 2025})},
        {"find": "South revenue", "text": f"{r(abs(s_chg), 1)}%", "recipe": {"op": "pct_change", "from": leaf("sum", sales, "revenue", {"region": "South", "month_month": "April"}), "to": leaf("sum", sales, "revenue", {"region": "South", "month_month": "June"})}},
        {"find": "missed its target", "text": f"Rs. {inr(gap + 15000)}", "recipe": {"op": "diff", "a": leaf("value", "targets", "target", {"region": "South"}), "b": leaf("sum", sales, "revenue", {"region": "South"})}},
        {"find": "more than", "text": f"₹{inr(floor_north)}", "recipe": leaf("sum", sales, "revenue", {"region": "North"})},
    ]
    expect = [
        {"find": "Total revenue was", "text": f"₹{inr(tot_r)}", "verdict": "MATCHED"},
        {"find": "That is about", "text": f"₹{lakh} lakh", "verdict": "MATCHED"},
        {"find": "North brought in", "text": f"{share}%", "verdict": "MATCHED"},
        {"find": "Average discount", "text": f"{r(avg_disc, 1)}%", "verdict": "MATCHED"},
        {"find": "Units sold in June", "text": f"{units_june:,}", "verdict": "MATCHED"},
        {"find": "South revenue", "text": f"{r(abs(s_chg), 1)}%", "verdict": "MATCHED"},
        {"find": "missed its target", "text": f"Rs. {inr(gap + 15000)}", "verdict": "WRONG"},
        {"find": "more than", "text": f"₹{inr(floor_north)}", "verdict": "MATCHED"},
        {"find": "between", "text": "10", "verdict": "NOT_CHECKED"},
        {"find": "between", "text": "12%", "verdict": "NOT_CHECKED"},
    ]
    write(d, recipes, expect)

# ---------------------------------------------------------------- m2: a US agency's CSV export and a Markdown report
def m2():
    d = case_dir('m2_us_csv')
    rows = [
        ('Search', 'Q1', '$12,450.00', '8.5%', '1,204', '"Brand terms, plus\ncompetitor terms"', '(1,200)'),
        ('Search', 'Q2', '$13,980.50', '9.1%', '1,377', 'Steady', '2,340'),
        ('Social', 'Q1', '$8,200.00', 'n/a', '642', 'New creative', '(3,050)'),
        ('Social', 'Q2', '$9,615.25', '6.2%', '-', 'Paused in May', '410'),
        ('Email', 'Q1', '$1,150.00', '22.0%', '388', '', '5,900'),
        ('Email', 'Q2', '$1,320.75', '23.4%', '402', 'Better list', '6,120'),
    ]
    lines = ['Channel,Quarter,Spend,CTR,Leads,Notes,Net']
    for x in rows:
        lines.append(','.join(['"' + v + '"' if (',' in v and not v.startswith('"')) else v for v in x]))
    open(os.path.join(d, 'campaigns.csv'), 'w', encoding='utf-8-sig').write('\r\n'.join(lines) + '\r\n')
    spend = [D(x[2].replace('$', '').replace(',', '')) for x in rows]
    tot = sum(spend)
    q2 = sum(s for s, x in zip(spend, rows) if x[1] == 'Q2'); q1 = tot - q2
    chg = (q2 - q1) / q1 * 100
    leads = sum(int(x[4].replace(',', '')) for x in rows if x[4] != '-')
    net = sum(D(x[6].replace(',', '').replace('(', '-').replace(')', '')) for x in rows)
    email_ctr = (D('22.0') + D('23.4')) / 2
    report = f"""# Paid media, first half

| Channel | Spend |
|---|---|
| Search | $26.4k |

- Total spend came to approx. ${r(tot / 1000, 1)}k across all channels.
- Spend in Q2 was up {r(chg, 1)}% vs. Q1.
- We generated {leads:,} leads in total.
- Net result was ${net:,.0f}.
- Email click-through averaged {r(email_ctr, 1)}%.
- Search spend was $26.5k.
"""
    open(os.path.join(d, 'report.md'), 'w').write(report)
    T = 'campaigns'
    recipes = [
        {"find": "Total spend came", "text": f"${r(tot / 1000, 1)}k", "recipe": leaf("sum", T, "spend")},
        {"find": "Spend in Q2", "text": f"{r(chg, 1)}%", "recipe": {"op": "pct_change", "from": leaf("sum", T, "spend", {"quarter": "Q1"}), "to": leaf("sum", T, "spend", {"quarter": "Q2"})}},
        {"find": "leads in total", "text": f"{leads:,}", "recipe": leaf("sum", T, "leads")},
        {"find": "Net result", "text": f"${net:,.0f}", "recipe": leaf("sum", T, "net")},
        {"find": "Email click-through", "text": f"{r(email_ctr, 1)}%", "recipe": leaf("avg", T, "ctr", {"channel": "Email"})},
        {"find": "Search spend was", "text": "$26.5k", "recipe": leaf("sum", T, "spend", {"channel": "Search"})},
    ]
    s_search = sum(s for s, x in zip(spend, rows) if x[0] == 'Search')
    expect = [
        {"find": "| Search |", "text": "$26.4k", "verdict": "NOT_CHECKED"},
        {"find": "Total spend came", "text": f"${r(tot / 1000, 1)}k", "verdict": "MATCHED"},
        {"find": "Spend in Q2", "text": f"{r(chg, 1)}%", "verdict": "MATCHED"},
        {"find": "leads in total", "text": f"{leads:,}", "verdict": "MATCHED"},
        {"find": "Net result", "text": f"${net:,.0f}", "verdict": "MATCHED"},
        {"find": "Email click-through", "text": f"{r(email_ctr, 1)}%", "verdict": "MATCHED"},
        {"find": "Search spend was", "text": "$26.5k", "verdict": "WRONG" if r(s_search / 1000, 1) != D('26.5') else "MATCHED"},
    ]
    write(d, recipes, expect)

# ---------------------------------------------------------------- m3: a Word report in euros, sheet totals made by formulas
def m3():
    d = case_dir('m3_eu_word')
    wb = openpyxl.Workbook(); ws = wb.active; ws.title = 'P&L'
    ws.append(['Line', 'FY2025', 'FY2026'])
    data = [('Revenue', 4200000, 4830000), ('Cost of sales', -2310000, -2560000), ('Operating costs', -1150000, -1290000)]
    for x in data: ws.append(list(x))
    ws.append(['Gross profit', '=B2+B3', '=C2+C3'])
    ws.append(['Operating profit', '=B2+B3+B4', '=C2+C3+C4'])
    tmp = os.path.join(d, 'raw.xlsx'); wb.save(tmp)
    subprocess.run(['soffice', '--headless', '--convert-to', 'xlsx:Calc MS Excel 2007 XML', '--outdir', os.path.join(d, 'conv'), tmp], check=True, capture_output=True)
    os.replace(os.path.join(d, 'conv', 'raw.xlsx'), os.path.join(d, 'pnl.xlsx')); os.rmdir(os.path.join(d, 'conv')); os.remove(tmp)
    rev25, rev26 = 4200000, 4830000
    gp26 = 4830000 - 2560000; op26 = gp26 - 1290000
    growth = r(D(rev26 - rev25) / rev25 * 100, 0)
    gm = r(D(gp26) / rev26 * 100, 1)
    from docx import Document
    doc = Document()
    doc.add_heading('Annual results FY2026', 1)
    doc.add_paragraph(f'Revenue grew {growth}% to €{r(D(rev26) / 1000000, 2)} million.')
    doc.add_paragraph(f'Gross margin was {gm}%, compared with {r(D(4200000 - 2310000) / rev25 * 100, 1)}% a year earlier.')
    doc.add_paragraph(f'Operating profit reached €{op26 / 1000000:.2f}m.')
    doc.add_paragraph('Operating costs rose by roughly 12%.')
    tb = doc.add_table(rows=2, cols=2)
    tb.cell(0, 0).text = 'Line'; tb.cell(0, 1).text = 'FY2026'
    tb.cell(1, 0).text = 'Revenue'; tb.cell(1, 1).text = '€4,830,000'
    doc.save(os.path.join(d, 'report.docx'))
    T = 'p_l'
    cost_chg = D(1290000 - 1150000) / 1150000 * 100
    recipes = [
        {"find": "Revenue grew", "text": f"{growth}%", "recipe": {"op": "pct_change", "from": leaf("value", T, "fy2025", {"line": "Revenue"}), "to": leaf("value", T, "fy2026", {"line": "Revenue"})}},
        {"find": "Revenue grew", "text": f"€{r(D(rev26) / 1000000, 2)} million", "recipe": leaf("value", T, "fy2026", {"line": "Revenue"})},
        {"find": "Gross margin was", "text": f"{gm}%", "recipe": {"op": "ratio", "of": leaf("value", T, "fy2026", {"line": "Gross profit"}), "to": leaf("value", T, "fy2026", {"line": "Revenue"}), "percent": True}},
        {"find": "Gross margin was", "text": f"{r(D(4200000 - 2310000) / rev25 * 100, 1)}%", "recipe": {"op": "ratio", "of": leaf("value", T, "fy2025", {"line": "Gross profit"}), "to": leaf("value", T, "fy2025", {"line": "Revenue"}), "percent": True}},
        {"find": "Operating profit reached", "text": f"€{op26 / 1000000:.2f}m", "recipe": leaf("value", T, "fy2026", {"line": "Operating profit"})},
        {"find": "Operating costs rose", "text": "12%", "recipe": {"op": "pct_change", "from": {"op": "value", "table": T, "column": "fy2025", "where": {"line": "Operating costs"}}, "to": {"op": "value", "table": T, "column": "fy2026", "where": {"line": "Operating costs"}}}},
    ]
    expect = [
        {"find": "Revenue grew", "text": f"{growth}%", "verdict": "MATCHED"},
        {"find": "Revenue grew", "text": f"€{r(D(rev26) / 1000000, 2)} million", "verdict": "MATCHED"},
        {"find": "Gross margin was", "text": f"{gm}%", "verdict": "MATCHED"},
        {"find": "Gross margin was", "text": f"{r(D(4200000 - 2310000) / rev25 * 100, 1)}%", "verdict": "MATCHED"},
        {"find": "Operating profit reached", "text": f"€{op26 / 1000000:.2f}m", "verdict": "MATCHED"},
        {"find": "Operating costs rose", "text": "12%", "verdict": "MATCHED"},
        {"find": "€4,830,000", "text": "€4,830,000", "verdict": "NOT_CHECKED"},
    ]
    print('m3 operating costs change', cost_chg)
    write(d, recipes, expect)

# ---------------------------------------------------------------- odd uploads for the web flow test (web/test/e2e.sh)
def odd():
    d = os.path.join(HERE, 'odd'); shutil.rmtree(d, ignore_errors=True); os.makedirs(d)
    wb = openpyxl.Workbook(); ws = wb.active; ws['A1'] = 'Only a title, no table'; wb.save(os.path.join(d, 'title_only.xlsx'))
    # a CSV saved by Excel on Windows: not UTF-8, with a euro sign and a semicolon separator
    open(os.path.join(d, 'windows.csv'), 'wb').write('Item;Cost\r\nPaper;€12\r\nInk;€30\r\n'.encode('windows-1252'))
    open(os.path.join(d, 'cost_report.txt'), 'w').write('Supplies cost €42 in total.\n')
    open(os.path.join(d, 'no_numbers.txt'), 'w').write('This note has no figures in it at all.\n')

if __name__ == '__main__':
    m1(); m2(); m3(); odd(); print('made m1, m2, m3 and the odd uploads')
