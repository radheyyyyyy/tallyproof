#!/usr/bin/env bash
# End-to-end test of the web checker. Start the app first, then: bash e2e.sh <app log file> <tests folder>
set -u
LOG=$1; T=$2; B=http://localhost:8080; J=/tmp/tp-e2e; rm -rf $J; mkdir -p $J
C="curl -s --noproxy localhost"
pass=0; fail=0
ok() { if [ "$1" = "$2" ]; then pass=$((pass+1)); echo "PASS $3"; else fail=$((fail+1)); echo "FAIL $3 (got '$1', want '$2')"; fi; }
code() { $C -o /dev/null -w "%{http_code}" "$@"; }
dl() { f=$1; shift; $C -o "$f" -w "%{http_code}" "$@"; }   # download to a file, print the status
H='-H X-Tallyproof:1'

lastlink() { grep -a -A1 "SIGN-IN LINK for $1" $LOG | tail -1 | sed 's/.*#//' | tr -d ' \r'; }
signin() { # email cookiejar
  $C $H -H 'Content-Type: application/json' -d "{\"email\":\"$1\"}" $B/api/auth/request > /dev/null
  sleep 0.5
  $C -c $2 $H -H 'Content-Type: application/json' -d "{\"token\":\"$(lastlink $1)\"}" -o /dev/null -w "%{http_code}" $B/api/auth/verify
}
lastcode() { grep -a "SIGN-IN CODE for $1:" $LOG | tail -1 | sed 's/.*: *//' | tr -d ' \r'; }
askcode() { $C $H -H 'Content-Type: application/json' -d "{\"email\":\"$1\"}" -o /dev/null -w "%{http_code}" ${2:-} $B/api/auth/request; sleep 0.5; }
usecode() { # email code cookiejar -> status
  $C -c $3 $H -H 'Content-Type: application/json' -d "{\"email\":\"$1\",\"code\":\"$2\"}" -o /dev/null -w "%{http_code}" $B/api/auth/code
}
waitdone() { # cookiejar id
  [ -z "${2:-}" ] && { echo NOID; return; }; for i in $(seq 1 60); do s=$($C -b $1 $B/api/checks/$2 | python3 -c "import json,sys; print(json.load(sys.stdin).get(\"status\",\"ERR\"))" 2>/dev/null); [ "$s" = DONE -o "$s" = FAILED -o "$s" = ERR ] && break; sleep 1; done; echo $s
}

ok "$(code $B/api/me)" 401 "private API needs sign-in"
ok "$(code -X POST -H 'Content-Type: application/json' -d '{"email":"a@b.co"}' $B/api/auth/request)" 403 "changes need the custom header"
ok "$(code $H -H 'Content-Type: application/json' -d '{"email":"not-an-email"}' $B/api/auth/request)" 400 "bad email refused"
ok "$(signin alice@example.com $J/a)" 200 "sign-in link works"
ok "$(code -c $J/x $H -H 'Content-Type: application/json' -d "{\"token\":\"$(lastlink alice@example.com)\"}" $B/api/auth/verify)" 400 "same link can't be used twice"
ok "$($C -b $J/a $B/api/me | python3 -c 'import json,sys; d=json.load(sys.stdin); print(d["email"], d["used"], d["limit"])')" "alice@example.com 0 10" "account and free tier"

# a PDF report with an Excel source
id=$($C -b $J/a $H -F report=@$T/cases/case03/report.pdf -F sheets=@$T/cases/case03/source.xlsx $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin)["id"])')
ok "$(waitdone $J/a $id)" DONE "PDF + Excel check runs"
$C -b $J/a $B/api/checks/$id > $J/c3.json
web=$(python3 -c 'import json; d=json.load(open("'$J'/c3.json")); print(d["matched"], d["wrong"], d["notChecked"])')
cli=$(java -jar $CLI check $T/cases/case03/report.pdf $T/cases/case03/source.xlsx 2>/dev/null | grep -o "Matched [0-9]*, wrong [0-9]*, couldn't check [0-9]*" | sed "s/Matched //; s/, wrong / /; s/, couldn't check / /")
ok "$web" "$cli" "web result equals the tested engine's result"
planted=$(python3 -c 'import json; print(sum(1 for f in json.load(open("'$T'/answer-keys/case03.json"))["figures"] if not f["correct"]))')
ok "$(python3 -c 'import json; print(json.load(open("'$J'/c3.json"))["wrong"])')" "$planted" "every planted wrong figure in case03 marked wrong"

# a Word report with two CSV files
id2=$($C -b $J/a $H -F report=@$T/cases/case08/report.docx -F sheets=@$T/cases/case08/monthly.csv -F sheets=@$T/cases/case08/yearly.csv $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id","none"))')
ok "$(waitdone $J/a $id2)" DONE "Word + 2 CSV check runs"

ok "$(code -b $J/a $H -F report=@$T/cases/case03/source.xlsx -F sheets=@$T/cases/case03/source.xlsx $B/api/checks)" 400 "wrong report type refused"

# fix one figure's recipe: point a matched figure at the wrong column, it must turn Wrong
python3 - $J/c3.json > $J/fix.json <<'PY'
import json,sys
d=json.load(open(sys.argv[1]))
f=[x for x in d["figures"] if x["verdict"]=="MATCHED" and x.get("recipe",{}).get("op")=="sum"][0]
r=f["recipe"]; r["op"]="max"
print(json.dumps({"n":f["n"],"body":{"recipe":r}}))
PY
n=$(python3 -c 'import json; print(json.load(open("'$J'/fix.json"))["n"])')
body=$(python3 -c 'import json; print(json.dumps(json.load(open("'$J'/fix.json"))["body"]))')
ok "$($C -b $J/a $H -H 'Content-Type: application/json' -d "$body" $B/api/checks/$id/figures/$n/fix | python3 -c 'import json,sys; d=json.load(sys.stdin); print(d["verdict"], d.get("fixed"))')" "WRONG True" "fixing a recipe re-runs that figure"

# proof links
p1=$($C -b $J/a $H -H 'Content-Type: application/json' -d '{"showNumbers":true}' $B/api/checks/$id/proofs | python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])')
$C $B/api/proof/$p1 > $J/p1.json
ok "$(python3 -c 'import json; print(json.load(open("'$J'/p1.json"))["signatureValid"])')" True "proof link is signed"
ok "$(code $B/p/$p1)" 200 "proof page opens without signing in"
ok "$(python3 -c 'import json; r=json.loads(json.load(open("'$J'/p1.json"))["record"]); print(r["counts"]["total"]>0, any("sourceValue" in f for f in r["figures"]))')" "True True" "numbers shown when chosen"
p2=$($C -b $J/a $H -H 'Content-Type: application/json' -d '{"showNumbers":false}' $B/api/checks/$id/proofs | python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])')
ok "$($C $B/api/proof/$p2 | python3 -c 'import json,sys,re; r=json.loads(json.load(sys.stdin)["record"]); print(any(re.search(r"\d",f["sentence"]+f["figure"]) for f in r["figures"]), any("sourceValue" in f for f in r["figures"]))')" "False False" "numbers hidden when chosen"
key=$($C $B/api/proof-key | python3 -c 'import json,sys; print(json.load(sys.stdin)["publicKey"])')
ok "$(java -jar $CLI verify $J/p1.json --key $key 2>/dev/null | head -1 | cut -d: -f1)" "SIGNATURE VALID" "proof verifies offline with the open-source engine"
python3 -c 'import json; d=json.load(open("'$J'/p1.json")); d["record"]=d["record"].replace("\"WRONG\"","\"MATCHED\""); json.dump(d,open("'$J'/fake.json","w"))'
ok "$(java -jar $CLI verify $J/fake.json --key $key 2>/dev/null | head -1 | cut -d: -f1)" "SIGNATURE NOT VALID" "an edited proof is caught"

# another person can't see Alice's check or turn off her link
# the second user signs in with the 6-digit code from the email instead of the link
ok "$(askcode bob@example.com)" 200 "second user asks for a sign-in email"
bc=$(lastcode bob@example.com); bl=$(lastlink bob@example.com)
ok "$(echo "$bc" | grep -cE '^[0-9]{6}$')" 1 "the email carries a 6-digit code"
ok "$(usecode bob@example.com 12a456 $J/x) $(usecode bob@example.com '' $J/x) $(usecode alice@example.com $bc $J/x)" "400 400 400" "a code with letters, an empty code, or bob's code for another email are refused"
ok "$(usecode bob@example.com "${bc:0:3} ${bc:3:3}" $J/b)" 200 "the right code signs in, with or without the space"
ok "$($C -b $J/b $B/api/me | python3 -c 'import json,sys; print(json.load(sys.stdin)["email"])')" "bob@example.com" "the code gives the right account"
ok "$(usecode bob@example.com $bc $J/x)" 400 "the same code can't be used twice"
ok "$(code -c $J/x $H -H 'Content-Type: application/json' -d "{\"token\":\"$bl\"}" $B/api/auth/verify)" 400 "once the code is used, the link in the same email stops working too"
# five wrong codes lock that email's code and its link
# (sent from another loopback address, since each address may ask for only 5 sign-in emails in 10 minutes)
ok "$(askcode dave@example.com "--interface 127.0.0.2")" 200 "a fourth user asks for a sign-in email"
dc=$(lastcode dave@example.com); dl_=$(lastlink dave@example.com); wrong=$(printf '%06d' $(( (10#$dc + 1) % 1000000 )))
r=""; for i in 1 2 3 4 5; do r="$r$(usecode dave@example.com $wrong $J/x) "; done
ok "$r" "400 400 400 400 400 " "wrong codes are refused"
ok "$(usecode dave@example.com $dc $J/x)" 400 "after 5 wrong tries even the right code stops working"
ok "$(code -c $J/x $H -H 'Content-Type: application/json' -d "{\"token\":\"$dl_\"}" $B/api/auth/verify)" 400 "and the link in that email stops working too"
ok "$(code -b $J/b $B/api/checks/$id)" 404 "other users can't open a check"
ok "$(code -b $J/b $H -X POST $B/api/proofs/$p1/off)" 404 "other users can't turn off a link"
ok "$(code -b $J/a $H -X POST $B/api/proofs/$p1/off)" 200 "owner turns a link off"
ok "$(code $B/api/proof/$p1)" 404 "turned-off link is gone"

# delete files now
ok "$(code -b $J/a $H -X POST $B/api/checks/$id/delete-files)" 200 "owner deletes files"
ok "$(code -b $J/a $H -H 'Content-Type: application/json' -d "$body" $B/api/checks/$id/figures/$n/fix)" 410 "no fixing after files are deleted"
if [ -n "${PSQL:-}" ]; then
  ok "$($PSQL -tAc "select count(*) from stored_files where check_id='$id'")" 0 "deleted files are really gone from the database"
  ok "$($PSQL -tAc "select count(*) from stored_files where position('\\x504b0304'::bytea in sealed) = 1")" 0 "kept files are encrypted (no Excel or Word header readable)"
  ok "$($PSQL -tAc "select count(*) > 0 from stored_files")" t "other checks' files are still kept"
else echo "SKIP database file checks (set PSQL to a psql command to run them)"; fi
ok "$(find $DATA/uploads -type f 2>/dev/null | wc -l)" 0 "no opened files left on disk"

# ---- security checks
echo "plain text" > $J/fake.pdf
ok "$(code -b $J/a $H -F report=@$J/fake.pdf -F sheets=@$T/cases/case01/source.xlsx $B/api/checks)" 400 "a file whose contents don't match its type is refused"
python3 - "$T/cases/case01/source.xlsx" "$J/bomb.xlsx" <<'PY'
import sys, zipfile
src, out = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(src) as zi, zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zo:
    for it in zi.infolist():
        data = zi.read(it.filename)
        if it.filename.startswith("xl/worksheets/sheet"):
            data = data.replace(b"</sheetData>", b"<row r=\"999\"><c r=\"A999\" t=\"inlineStr\"><is><t>" + b"0" * (150 * 1024 * 1024) + b"</t></is></c></row></sheetData>")
        zo.writestr(it, data)
PY
ok "$([ $(stat -c %s $J/bomb.xlsx) -lt 2000000 ] && echo small)" small "zip bomb test file is small on disk"
bid=$($C -b $J/a $H -F report=@$T/cases/case01/report.txt -F sheets=@$J/bomb.xlsx $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
ok "$(waitdone $J/a $bid)" FAILED "a zip bomb spreadsheet is refused"
ok "$($C -b $J/a $B/api/checks/$bid | python3 -c 'import json,sys; e=json.load(sys.stdin).get("error",""); print("plain" if ("/" not in e and "Exception" not in e and "at " not in e[:3]) else e)')" plain "its error message shows no file paths or code details"
ok "$(curl -s --noproxy localhost -m 5 -o /dev/null -w '%{http_code}' -H X-Tallyproof:1 -H 'Content-Type: application/json' --data-binary @<(python3 -c 'print("{\"email\":\"" + "a"*200000 + "\"}")') $B/api/auth/request)" 413 "a huge request body is refused"
ok "$($C -D - -o /dev/null $B/ | grep -ci '^permissions-policy:')" 1 "safety headers are sent"
ok "$($C -b $J/a $B/api/checks/not-an-id | grep -ci 'exception\|trace\|org\.')" 0 "error replies show no code details"
$C $H -H 'Content-Type: application/json' -d '{"email":"race@example.com"}' $B/api/auth/request > /dev/null; sleep 0.5
tok=$(lastlink race@example.com)
for k in 1 2 3 4; do ($C $H -H 'Content-Type: application/json' -d "{\"token\":\"$tok\"}" -o /dev/null -w "%{http_code}\n" $B/api/auth/verify > $J/race$k) & done; wait
ok "$(cat $J/race* | grep -c 200)" 1 "a sign-in link works only once, even when clicked 4 times at once"

# ---- messy, realistic files (tests/messy): each upload type runs, nothing breaks, dates and times aren't figures
M=$(dirname $T)/messy
ok "$(signin carol@example.com $J/c)" 200 "third user signs in"
m1=$($C -b $J/c $H -F report=@$M/m1_india_sales/report.txt -F sheets=@$M/m1_india_sales/sales.xlsx $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
ok "$(waitdone $J/c $m1)" DONE "Excel with a title row, merged cells, a total row and lakh figures runs"
ok "$($C -b $J/c $B/api/checks/$m1 | python3 -c 'import json,sys; f=[x["figure"] for x in json.load(sys.stdin)["figures"]]; print(sorted(set(f) & {"-26","-06","-12","30","63,139","00,000"}))')" "[]" "dates, times, year ranges and lakh numbers are read as written"
m2=$($C -b $J/c $H -F report=@$M/m2_us_csv/report.md -F sheets=@$M/m2_us_csv/campaigns.csv $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
ok "$(waitdone $J/c $m2)" DONE "Markdown report with a CSV that has quoted line breaks runs"
m3=$($C -b $J/c $H -F report=@$M/m3_eu_word/report.docx -F sheets=@$M/m3_eu_word/pnl.xlsx $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
ok "$(waitdone $J/c $m3)" DONE "Word report with a formula sheet runs"
m4=$($C -b $J/c $H -F report=@$M/odd/cost_report.txt -F sheets=@$M/odd/windows.csv $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
ok "$(waitdone $J/c $m4)" DONE "a CSV saved by Excel on Windows (semicolons, not UTF-8) runs"
ok "$($C -b $J/c $B/api/checks/$m4 | python3 -c 'import json,sys; print(json.load(sys.stdin)["matched"])')" 1 "and its figure is checked"
m5=$($C -b $J/c $H -F report=@$M/odd/cost_report.txt -F sheets=@$M/odd/title_only.xlsx $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
ok "$(waitdone $J/c $m5)" FAILED "a sheet with no table is refused"
ok "$($C -b $J/c $B/api/checks/$m5 | python3 -c 'import json,sys; print("column names" in json.load(sys.stdin).get("error",""))')" True "with a message that says why"
m6=$($C -b $J/c $H -F report=@$M/odd/no_numbers.txt -F sheets=@$M/odd/windows.csv $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
ok "$(waitdone $J/c $m6)" DONE "a report with no figures finishes"
done_n=$($C -b $J/c $B/api/checks | python3 -c 'import json,sys; print(sum(1 for c in json.load(sys.stdin) if c["status"]!="FAILED"))')
ok "$($C -b $J/c $B/api/me | python3 -c 'import json,sys; print(json.load(sys.stdin)["used"])')" "$done_n" "a failed check doesn't use up the free allowance"

# ---- batch 1: live wait time, email when ready, rows used, plain-steps recipes
# (carol again: sign-in emails are limited to 5 per 10 minutes from one address)
d1=$($C -b $J/c $H -F report=@$T/cases/case03/report.pdf -F sheets=@$T/cases/case03/source.xlsx -F notify=true $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
d2=$($C -b $J/c $H -F report=@$T/cases/case01/report.txt -F sheets=@$T/cases/case01/source.xlsx $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
ok "$($C -b $J/c $B/api/checks/$d2 | python3 -c 'import json,sys; d=json.load(sys.stdin); p=d.get("progress") or {}; print(d["status"], p.get("stage"), p.get("ahead",0) >= 1, p.get("secondsLeft",0) > 0)')" "QUEUED wait True True" "a check waiting in line says how many are ahead and about how long"
ok "$($C -b $J/c $B/api/checks/$d1 | python3 -c 'import json,sys; d=json.load(sys.stdin); p=d.get("progress") or {}; print(d["status"], p.get("stage") in ("read","find","check"), p.get("steps"), p.get("secondsLeft",0) > 0, d["notify"])')" "RUNNING True 3 True True" "a running check says its step and seconds left, and remembers the email choice"
ok "$($C -b $J/c $B/api/checks | python3 -c 'import json,sys; print(all("progress" in c for c in json.load(sys.stdin) if c["status"] in ("QUEUED","RUNNING")))')" True "the dashboard list carries the progress too"
ok "$(code -b $J/c $H -H 'Content-Type: application/json' -d '{"on":true}' $B/api/checks/$d2/notify)" 200 "email can be switched on while a check waits"
ok "$(code -b $J/b $H -H 'Content-Type: application/json' -d '{"on":true}' $B/api/checks/$d2/notify)" 404 "another person can't switch on someone else's email"
ok "$(waitdone $J/c $d1) $(waitdone $J/c $d2)" "DONE DONE" "both checks finish"
sleep 1
ok "$(grep -ac "CHECK READY EMAIL for carol@example.com: Your Tickfig check is ready" $LOG)" 2 "one ready email for each check that asked (both, even the one switched on while waiting)"
ok "$(grep -a -A1 "CHECK READY EMAIL for carol@example.com" $LOG | grep -c "/app.html#$d1")" 1 "the email links to the check inside the signed-in app"
ok "$($C -b $J/c $B/api/checks/$d1 | python3 -c 'import json,sys; d=json.load(sys.stdin); print("progress" in d, "notifiedAt" in d)')" "False True" "a finished check has no progress and records that the email went"
ok "$(code -b $J/c $H -H 'Content-Type: application/json' -d '{"on":true}' $B/api/checks/$d1/notify)" 409 "a finished check can't ask for an email"
ok "$($C -b $J/c $B/api/me | python3 -c 'import json,sys; print(json.load(sys.stdin)["month"]["wrong"])')" "$($C -b $J/c $B/api/checks | python3 -c 'import json,sys; print(sum(c["wrong"] for c in json.load(sys.stdin) if c["status"]=="DONE"))')" "the month's totals add up the finished checks"
$C -b $J/c $B/api/checks/$d1/columns > $J/cols.json
ok "$(python3 -c 'import json; t=json.load(open("'$J'/cols.json")); print(len(t)>0 and all(len(x["columns"])>0 and "header" in x["columns"][0] for x in t))')" True "the recipe editor gets each table's columns, with the file's own names"
ok "$(code -b $J/b $B/api/checks/$d1/columns)" 404 "another person can't list someone else's columns"
fn=$($C -b $J/c $B/api/checks/$d1 | python3 -c 'import json,sys; print([f["n"] for f in json.load(sys.stdin)["figures"] if f.get("recipe")][0])')
$C -b $J/c $B/api/checks/$d1/figures/$fn/rows > $J/rows.json
ok "$(python3 -c 'import json; p=json.load(open("'$J'/rows.json")); print(len(p)>0 and all(x["total"]>=len(x["rows"])>0 and len(x["headers"])==len(x["rows"][0]) for x in p))')" True "rows used: each part lists its rows under the file's column names"
ok "$(code -b $J/b $B/api/checks/$d1/figures/$fn/rows)" 404 "another person can't see someone else's rows"
ok "$(code -b $J/c $B/api/checks/$d1/figures/9999/rows)" 404 "a figure that doesn't exist has no rows"
tbl=$(python3 -c 'import json; print(json.load(open("'$J'/cols.json"))[0]["name"])')
ok "$($C -b $J/c $H -H 'Content-Type: application/json' -d "{\"recipe\":{\"op\":\"count\",\"table\":\"$tbl\"}}" $B/api/checks/$d1/rows | python3 -c 'import json,sys; p=json.load(sys.stdin); print(p[0]["total"] > 0)')" True "rows for a recipe being edited, before re-checking with it"
ok "$($C -b $J/c $H -H 'Content-Type: application/json' -d "{\"recipe\":{\"op\":\"sum\",\"table\":\"$tbl\",\"column\":\"x\\\" ; DROP TABLE $tbl; --\"}}" $B/api/checks/$d1/rows | python3 -c 'import json,sys; e=json.load(sys.stdin).get("error",""); print("no column" in e, "query failed" in e)')" "True False" "a made-up column in an edited recipe is refused by name, never run"
ok "$($C -b $J/c $H -H 'Content-Type: application/json' -d "{\"recipe\":{\"op\":\"sum\",\"table\":\"$tbl\",\"column\":\"x\",\"where\":{\"a\":{\"exec\":1}}}}" -o /dev/null -w '%{http_code}' $B/api/checks/$d1/rows)" 400 "an unknown comparison in a filter is refused"
deep=$(python3 -c 'import json; r={"op":"count","table":"'$tbl'"}
for i in range(20): r={"op":"diff","a":r,"b":{"op":"count","table":"'$tbl'"}}
print(json.dumps({"recipe":r}))')
ok "$(code -b $J/c $H -H 'Content-Type: application/json' -d "$deep" $B/api/checks/$d1/rows)" 400 "a recipe nested too deeply is refused"
ok "$(code -b $J/c $H -X POST $B/api/checks/$d2/delete-files)" 200 "files deleted on the second check"
ok "$(code -b $J/c $B/api/checks/$d2/columns) $(code -b $J/c $B/api/checks/$d2/figures/0/rows)" "410 410" "no columns or rows once the files are deleted"
for k in $(seq 1 3); do $C -b $J/c $B/api/checks/$d1/figures/$fn/rows -o /dev/null & done; wait
ok "$(code -b $J/c $B/api/checks/$d1/figures/$fn/rows)" 200 "several looks at once still work"
ok "$(find $DATA/uploads -type f 2>/dev/null | wc -l)" 0 "looking at rows leaves no opened files on disk"

# ---- batch 2: fixes, likely causes, review, strictness, exports, PDF, new versions (bob has a free allowance left)
b1=$($C -b $J/b $H -F report=@$T/cases/case01/report.txt -F sheets=@$T/cases/case01/source.xlsx $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
ok "$(waitdone $J/b $b1)" DONE "batch 2 check runs"
$C -b $J/b $B/api/checks/$b1 > $J/b1.json
ok "$(python3 -c 'import json; d=json.load(open("'$J'/b1.json")); w=[f for f in d["figures"] if f["verdict"]=="WRONG"]; print(len(w)>0 and all(f.get("suggestion") and f["suggestion"] in f.get("suggestedSentence","") for f in w if f.get("sourceValue")))')" True "every wrong figure has a suggested fix, written into its sentence"
ok "$(python3 -c 'import json; d=json.load(open("'$J'/b1.json")); w=[f for f in d["figures"] if f["verdict"]=="WRONG"]; print(all(f.get("cause") for f in w))')" True "every wrong figure has a likely cause in plain words"
ok "$(python3 -c 'import json; d=json.load(open("'$J'/b1.json")); print(d["strictness"], d["history"][0]["what"].startswith("Uploaded"), any(h["what"].startswith("Checked:") for h in d["history"]))')" "exact True True" "the check starts exact and its history records the upload and the result"
ok "$(code -b $J/b $H -F report=@$T/cases/case01/report.txt -F sheets=@$T/cases/case01/source.xlsx -F strictness=loose $B/api/checks)" 400 "an unknown strictness is refused"
wn=$(python3 -c 'import json; d=json.load(open("'$J'/b1.json")); print([f["n"] for f in d["figures"] if f["verdict"]=="WRONG"][0])')
ok "$($C -b $J/b $H -H 'Content-Type: application/json' -d '{"reviewed":true,"note":"asked Priya to fix"}' $B/api/checks/$b1/figures/$wn/review | python3 -c 'import json,sys; d=json.load(sys.stdin); print(d["reviewed"], d["reviewNote"])')" "True asked Priya to fix" "a figure can be marked reviewed with a note"
ok "$($C -b $J/b $B/api/checks/$b1 | python3 -c 'import json,sys; d=json.load(sys.stdin); print(d["reviewed"], any("Marked" in h["what"] and "Priya" in h["what"] for h in d["history"]))')" "1 True" "the review count and the history show it"
ok "$($C -b $J/b $H -H 'Content-Type: application/json' -d "{\"reviewed\":true,\"note\":\"$(python3 -c 'print("x"*900)')\"}" $B/api/checks/$b1/figures/$wn/review | python3 -c 'import json,sys; print(len(json.load(sys.stdin)["reviewNote"]))')" 300 "a long note is cut to 300 characters"
ok "$(code -b $J/b $H -H 'Content-Type: application/json' -d '{"reviewed":true,"note":{"a":1}}' $B/api/checks/$b1/figures/$wn/review)" 400 "a note that isn't text is refused"
ok "$(code -b $J/c $H -H 'Content-Type: application/json' -d '{"reviewed":true}' $B/api/checks/$b1/figures/$wn/review)" 404 "another person can't review someone else's figure"
ok "$(code -b $J/b $H -H 'Content-Type: application/json' -d '{"reviewed":true}' $B/api/checks/$b1/figures/999/review)" 404 "a figure that doesn't exist can't be reviewed"
# downloads
ok "$(dl $J/b1.csv -b $J/b $B/api/checks/$b1/export.csv) $(python3 -c 'print(open("'$J'/b1.csv","rb").read(3).hex())') $(python3 -c 'import csv,json; r=list(csv.reader(open("'$J'/b1.csv",encoding="utf-8-sig"))); d=json.load(open("'$J'/b1.json")); print(len(r)-1==len(d["figures"]), r[0][2])')" "200 efbbbf True Figure in the report" "CSV export: one row per figure, readable by Excel (UTF-8 mark)"
ok "$(dl $J/b1.xlsx -b $J/b $B/api/checks/$b1/export.xlsx) $(python3 -c '
import zipfile,json,re
z=zipfile.ZipFile("'$J'/b1.xlsx"); names=z.namelist()
wb=z.read("xl/workbook.xml").decode(); d=json.load(open("'$J'/b1.json"))
rows=len(re.findall(r"<row ", z.read("xl/worksheets/sheet1.xml").decode()))
print(rows-1==len(d["figures"]), "Figures" in wb and "Summary" in wb)')" "200 True True" "Excel export: a Figures sheet with a row per figure, and a Summary sheet"
ok "$(dl $J/b1.pdf -b $J/b $B/api/checks/$b1/report.pdf) $(head -c 4 $J/b1.pdf)" "200 %PDF" "marked-up PDF downloads"
if command -v pdftotext > /dev/null; then
pdftotext $J/b1.pdf $J/b1pdf.txt 2>/dev/null
ok "$(python3 -c 'import json; d=json.load(open("'$J'/b1.json")); import unicodedata; t=unicodedata.normalize("NFKC", open("'$J'/b1pdf.txt").read()); print(all(f["figure"] in t for f in d["figures"]), "Suggested fix" in t, "Likely cause" in t)')" "True True True" "the PDF lists every figure with its fix and likely cause"
else echo "SKIP reading the PDF's text (pdftotext isn't installed here)"; fi
ok "$(code -b $J/c $B/api/checks/$b1/export.csv) $(code -b $J/c $B/api/checks/$b1/report.pdf)" "404 404" "another person can't download someone else's results"
ok "$($C -b $J/b -D - -o /dev/null $B/api/checks/$b1/export.csv | grep -ci '^content-disposition: attachment')" 1 "downloads come as files, not pages"
ok "$(dl $J/b1fixed.txt -b $J/b $B/api/checks/$b1/corrected.txt) $(python3 -c 'import json; d=json.load(open("'$J'/b1.json")); t=open("'$J'/b1fixed.txt").read(); w=[f for f in d["figures"] if f["verdict"]=="WRONG" and f.get("suggestedSentence")]; print(all(f["suggestedSentence"] in t for f in w))')" "200 True" "the corrected report has every suggested fix in place"
# a new version: the corrected report, with the same spreadsheets reused
b2=$($C -b $J/b $H -F report=@$J/b1fixed.txt -F previous=$b1 $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
ok "$(waitdone $J/b $b2)" DONE "a new version runs with the same spreadsheets, without uploading them again"
$C -b $J/b $B/api/checks/$b2 > $J/b2.json
ok "$(python3 -c 'import json; a=json.load(open("'$J'/b1.json")); b=json.load(open("'$J'/b2.json")); k=b["compare"]; fixable=sum(1 for f in a["figures"] if f["verdict"]=="WRONG" and f.get("suggestedSentence")); print(len(k["fixed"])==fixable, len(k["newWrong"]), b["previousId"]==a["id"], any("same spreadsheets" in h["what"] for h in b["history"]))')" "True 0 True True" "the comparison shows every suggested fix as fixed and no new problems"
ok "$(code -b $J/c $H -F report=@$J/b1fixed.txt -F previous=$b1 $B/api/checks)" 404 "another person can't build on someone else's check"
ok "$(code -b $J/b $H -F report=@$J/b1fixed.txt -F previous=not-an-id $B/api/checks)" 400 "a bad earlier-check id is refused"
# strictness: looser can only turn wrong figures right, never the other way
ok "$($C -b $J/b $H -H 'Content-Type: application/json' -d '{"level":"two"}' $B/api/checks/$b1/strictness | python3 -c 'import json,sys; d=json.load(sys.stdin); a=json.load(open("'$J'/b1.json")); print(d["wrong"] <= a["wrong"] and d["matched"] >= a["matched"])')" True "checking again within 2% can only turn wrong figures into matches"
ok "$($C -b $J/b $B/api/checks/$b1 | python3 -c 'import json,sys; d=json.load(sys.stdin); f=[x for x in d["figures"] if x["n"]=='$wn'][0]; print(d["strictness"], f.get("reviewed"), any(h["what"].startswith("Checked again") for h in d["history"]))')" "two True True" "the new strictness is kept, review ticks survive, and the history says so"
ok "$($C -b $J/b $H -H 'Content-Type: application/json' -d '{"level":"exact"}' $B/api/checks/$b1/strictness | python3 -c 'import json,sys; d=json.load(sys.stdin); a=json.load(open("'$J'/b1.json")); print(d["wrong"]==a["wrong"])')" True "back to exact gives the first result again"
ok "$(code -b $J/b $H -H 'Content-Type: application/json' -d '{"level":"99"}' $B/api/checks/$b1/strictness) $(code -b $J/c $H -H 'Content-Type: application/json' -d '{"level":"two"}' $B/api/checks/$b1/strictness)" "400 404" "a bad level is refused, and only the owner can change it"
# changing a recipe clears that figure's review tick
rb=$(python3 -c 'import json; d=json.load(open("'$J'/b1.json")); f=[x for x in d["figures"] if x["n"]=='$wn'][0]; print(json.dumps({"recipe": f.get("recipe") or {"op":"count","table":"x"}}))')
$C -b $J/b $H -H 'Content-Type: application/json' -d "$rb" $B/api/checks/$b1/figures/$wn/fix > /dev/null
ok "$($C -b $J/b $B/api/checks/$b1 | python3 -c 'import json,sys; d=json.load(sys.stdin); f=[x for x in d["figures"] if x["n"]=='$wn'][0]; print(f.get("reviewed", False), any(h["what"].startswith("Changed how") for h in d["history"]))')" "False True" "changing how a figure is checked clears its review tick and is logged"
# a sentence that starts like a spreadsheet formula can't run as one in the CSV
printf 'Region,Revenue\nNorth,100\n' > $J/inj.csv
printf '=HYPERLINK("http://example.com","x") said revenue was 100 in North.\n' > $J/inj.txt
b3=$($C -b $J/b $H -F report=@$J/inj.txt -F sheets=@$J/inj.csv $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
ok "$(waitdone $J/b $b3)" DONE "a report whose sentence starts with = runs"
$C -b $J/b $B/api/checks/$b3/export.csv -o $J/inj-out.csv
ok "$(python3 -c 'import csv; r=list(csv.reader(open("'$J'/inj-out.csv",encoding="utf-8-sig"))); print(all(not c.startswith(("=","+","-","@")) for row in r for c in row), any(c.startswith("'"'"'=") for row in r for c in row))')" "True True" "CSV cells that look like formulas get an apostrophe, so they can't run"
ok "$(code -b $J/b $H -X POST $B/api/checks/$b2/delete-files) $(code -b $J/b $H -F report=@$J/b1fixed.txt -F previous=$b2 $B/api/checks)" "200 400" "a new version needs spreadsheets again once the earlier ones are deleted"

# a figure with no source: a best guess, and setting it aside
sed 's/Repeat buyers drove most of the change./Repeat buyers drove most of the change. The support team answered 1,240 customer emails in Q3./' $T/cases/case01/report.txt > $J/extra.txt
g1=$($C -b $J/b $H -F report=@$J/extra.txt -F sheets=@$T/cases/case01/source.xlsx $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
ok "$(waitdone $J/b $g1)" DONE "a report with a number that has no source runs"
$C -b $J/b $B/api/checks/$g1 > $J/g1.json
ok "$(python3 -c 'import json; d=json.load(open("'$J'/g1.json")); print(d["matched"], d["wrong"], d["notChecked"], d["figuresFound"])')" "6 4 1 11" "it can't tell about the extra number, and says how many figures it found"
un=$(python3 -c 'import json; print([f["n"] for f in json.load(open("'$J'/g1.json"))["figures"] if f["verdict"]=="NOT_CHECKED"][0])')
mt=$(python3 -c 'import json; print([f["n"] for f in json.load(open("'$J'/g1.json"))["figures"] if f["verdict"]=="MATCHED"][0])')
ok "$(code -b $J/b $B/api/checks/$g1/figures/$un/guess) $(code -b $J/b $B/api/checks/$g1/figures/99/guess) $(code -b $J/a $B/api/checks/$g1/figures/$un/guess)" "200 404 404" "a best guess is offered to the owner only"
ok "$($C -b $J/b $B/api/checks/$g1/figures/$mt/guess | python3 -c 'import json,sys; d=json.load(sys.stdin); print("recipe" in d and "value" in d)')" "True" "a guess comes with its recipe and the number it gives"
ok "$(code -b $J/b $H -H 'Content-Type: application/json' -d '{"aside":true}' $B/api/checks/$g1/figures/$mt/set-aside)" 409 "a figure that was checked can't be set aside"
ok "$(code -b $J/a $H -H 'Content-Type: application/json' -d '{"aside":true}' $B/api/checks/$g1/figures/$un/set-aside)" 404 "another user can't set a figure aside"
ok "$(code -b $J/b $H -H 'Content-Type: application/json' -d '{"aside":true}' $B/api/checks/$g1/figures/$un/set-aside)" 200 "the owner sets the extra number aside"
ok "$($C -b $J/b $B/api/checks/$g1 | python3 -c 'import json,sys; d=json.load(sys.stdin); f=[x for x in d["figures"] if x["n"]=='$un'][0]; print(d["matched"], d["wrong"], d["notChecked"], f.get("setAside"), any("aside" in e["what"] for e in d["history"]))')" "6 4 0 True True" "set aside, it no longer counts as can't tell, and the history says so"
ok "$(code -b $J/b $H -H 'Content-Type: application/json' -d '{"aside":false}' $B/api/checks/$g1/figures/$un/set-aside) $($C -b $J/b $B/api/checks/$g1 | python3 -c 'import json,sys; print(json.load(sys.stdin)["notChecked"])')" "200 1" "putting it back counts it again"

# batch 3: biggest mistakes first, clients and search, many reports at once, next month's report
ok "$(python3 -c 'import json; d=json.load(open("'$J'/g1.json")); w=[f for f in d["figures"] if f["verdict"]=="WRONG"]; print(all(f.get("offBy",0)>0 for f in w), all("offBy" not in f for f in d["figures"] if f["verdict"]!="WRONG"), max(w,key=lambda f:f["offBy"])["figure"])')" "True True 61%" "each wrong figure says how far off it is, and 61% against 16% is the biggest"
$C -b $J/b $B/api/checks/$g1/export.csv -o $J/g1.csv
ok "$(python3 -c 'import csv; r=list(csv.reader(open("'$J'/g1.csv",encoding="utf-8-sig"))); print(r[0][-1])')" "Off by (%)" "the CSV has an off-by column"
c1=$($C -b $J/b $H -F report=@$T/cases/case01/report.txt -F sheets=@$T/cases/case01/source.xlsx -F "client=  Mehta   Traders " $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
ok "$(waitdone $J/b $c1)" DONE "a check filed under a client runs"
ok "$($C -b $J/b $B/api/checks/$c1 | python3 -c 'import json,sys; print(json.load(sys.stdin).get("client"))')" "Mehta Traders" "the client name is kept, with spaces tidied"
c2=$($C -b $J/b $H -F report=@$J/extra.txt -F sameSheetsAs=$c1 -F "client=Mehta Traders" $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
ok "$(waitdone $J/b $c2)" DONE "a second report runs against the first one's spreadsheets, without uploading them again"
ok "$($C -b $J/b $B/api/checks/$c2 | python3 -c 'import json,sys; d=json.load(sys.stdin); print(d["matched"], d["wrong"], d["notChecked"], "previousId" in d, d["sheets"][0]["name"])')" "6 4 1 False source.xlsx" "it is checked as its own report, not as a new version"
ok "$(code -b $J/a $H -F report=@$J/extra.txt -F sameSheetsAs=$c1 $B/api/checks)" 404 "another person can't use someone else's spreadsheets"
ok "$($C -b $J/b "$B/api/checks?q=MEHTA" | python3 -c 'import json,sys; print(len(json.load(sys.stdin)))') $($C -b $J/b "$B/api/checks?q=extra" | python3 -c 'import json,sys; print(len(json.load(sys.stdin)))') $($C -b $J/b "$B/api/checks?q=%25" | python3 -c 'import json,sys; print(len(json.load(sys.stdin)))') $($C -b $J/a "$B/api/checks?q=mehta" | python3 -c 'import json,sys; print(len(json.load(sys.stdin)))')" "2 2 0 0" "search finds by client or report name, any case; a % is just a character; nobody sees another's checks"
ok "$($C -b $J/b "$B/api/checks?client=Mehta%20Traders" | python3 -c 'import json,sys; print(len(json.load(sys.stdin)))') $($C -b $J/b $B/api/clients | python3 -c 'import json,sys; print(json.dumps(json.load(sys.stdin)))')" '2 [{"name": "Mehta Traders", "checks": 2}]' "the client filter and the list of clients"
ok "$($C -b $J/b $H -H 'Content-Type: application/json' -d '{"client":"Patel \u0007& Sons"}' $B/api/checks/$c2/client) $(code -b $J/a $H -H 'Content-Type: application/json' -d '{"client":"x"}' $B/api/checks/$c2/client) $(code -b $J/b $H -H 'Content-Type: application/json' -d '{"client":5}' $B/api/checks/$c2/client)" '{"client":"Patel & Sons"} 404 400' "the owner can rename the client (hidden characters dropped); others can't; it must be text"
# next month's report: the figures you set by hand keep their setting
mt2=$(python3 -c 'import json; print([f["n"] for f in json.load(open("'$J'/g1.json"))["figures"] if f["verdict"]=="MATCHED" and f["figure"]=="658"][0])')
body=$(python3 -c 'import json; f=[x for x in json.load(open("'$J'/g1.json"))["figures"] if x["figure"]=="658"][0]; r=f["recipe"]; r["op"]="max"; print(json.dumps({"recipe":r}))')
ok "$($C -b $J/b $H -H 'Content-Type: application/json' -d "$body" $B/api/checks/$g1/figures/$mt2/fix | python3 -c 'import json,sys; print(json.load(sys.stdin)["verdict"])') $(code -b $J/b $H -H 'Content-Type: application/json' -d '{"aside":true}' $B/api/checks/$g1/figures/$un/set-aside)" "WRONG 200" "on last month's check one figure is set by hand and one is set aside"
sed 's/1,240/1,315/; s/658 new/702 new/' $J/extra.txt > $J/next.txt
g2=$($C -b $J/b $H -F report=@$J/next.txt -F previous=$g1 $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
ok "$(waitdone $J/b $g2)" DONE "next month's report runs with the same spreadsheets"
ok "$($C -b $J/b $B/api/checks/$g2 | python3 -c 'import json,sys; d=json.load(sys.stdin); fs=d["figures"]; a=[f for f in fs if f["figure"]=="702"][0]; b=[f for f in fs if f["figure"]=="1,315"][0]; print(d.get("reused"), a.get("reused"), a["recipe"]["op"], b.get("setAside"), d["notChecked"], any("checked your way" in e["what"] for e in d["history"]))')" "2 True max True 0 True" "the hand-set figure and the set-aside one keep their settings, though their numbers changed"

# the new name and the search basics
$C $B/ > $J/home.html
ok "$(python3 -c 'import sys; h=open("'$J'/home.html").read(); print("<title>Tickfig:" in h, "__BASE__" not in h, "rel=\"canonical\" href=\"http://localhost:8080/\"" in h, "application/ld+json" in h, "og:image" in h, "Tallyproof" not in h)')" "True True True True True True" "the home page is named Tickfig and carries its own address, share card and structured data"
ok "$($C $B/robots.txt | grep -c -E '^(Disallow: /p/|Disallow: /api/|Disallow: /app.html|Sitemap: http://localhost:8080/sitemap.xml)$')" 4 "robots.txt keeps private pages out and points to the sitemap"
ok "$($C $B/sitemap.xml | python3 -c 'import sys,xml.dom.minidom as m; d=m.parseString(sys.stdin.read()); print([e.firstChild.data for e in d.getElementsByTagName("loc")])')" "['http://localhost:8080/', 'http://localhost:8080/sample']" "the sitemap lists the home page and the sample"
ok "$(code $B/sample) $($C $B/sample | grep -c -E 'content="index, follow"|rel="canonical" href="http://localhost:8080/sample"|<title>Sample check')" "200 3" "the sample check has its own address that search engines may show"
ok "$($C $B/sample | grep -c -E 'og:url" content="http://localhost:8080/sample"|og:image" content="http://localhost:8080/brand/og.png"|twitter:card')" "3" "the sample has its own share card"
ok "$($C -o /dev/null -w '%{http_code}' -H 'Accept: text/html' $B/no-such-page) $($C -H 'Accept: text/html' $B/no-such-page | grep -c -E 'Page not found|name="robots" content="noindex"') $($C -o /dev/null -w '%{content_type}' $B/api/no-such-thing | cut -d';' -f1)" "404 2 application/json" "a mistyped address gets a real page-not-found page (kept out of search); the API still answers in JSON"
ok "$($C -D - -o /dev/null $B/p/abc | grep -ci '^x-robots-tag: noindex') $($C -D - -o /dev/null $B/app.html | grep -ci '^x-robots-tag: noindex') $($C -D - -o /dev/null $B/ | grep -ci '^x-robots-tag')" "1 1 0" "proof links and the signed-in app are kept out of search; the home page isn't"
ok "$(code -H 'Host: tallyproof-f3kk.onrender.com' $B/p/abc)" 200 "with no domain of its own yet, the old address stays where it is"
ok "$(code $B/brand/og.png) $(code $B/brand/icon-180.png)" "200 200" "the share picture and the phone icon are there"

# free tier: 10 a month
for i in $(seq 3 10); do
  r=$($C -b $J/a $H -F report=@$T/cases/case01/report.txt -F sheets=@$T/cases/case01/source.xlsx $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
  waitdone $J/a $r > /dev/null
done
ok "$(code -b $J/a $H -F report=@$T/cases/case01/report.txt -F sheets=@$T/cases/case01/source.xlsx $B/api/checks)" 402 "11th check in a month is refused"
ok "$(code -b $J/a $H -X POST $B/api/auth/logout)" 200 "sign out"
ok "$(code -b $J/a $B/api/me)" 401 "signed out for real"
echo "passed $pass, failed $fail"
