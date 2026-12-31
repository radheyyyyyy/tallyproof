#!/usr/bin/env bash
# End-to-end test of the web checker. Start the app first, then: bash e2e.sh <app log file> <tests folder>
set -u
LOG=$1; T=$2; B=http://localhost:8080; J=/tmp/tp-e2e; rm -rf $J; mkdir -p $J
C="curl -s --noproxy localhost"
pass=0; fail=0
ok() { if [ "$1" = "$2" ]; then pass=$((pass+1)); echo "PASS $3"; else fail=$((fail+1)); echo "FAIL $3 (got '$1', want '$2')"; fi; }
code() { $C -o /dev/null -w "%{http_code}" "$@"; }
H='-H X-Tallyproof:1'

lastlink() { grep -a -A1 "SIGN-IN LINK for $1" $LOG | tail -1 | sed 's/.*#//' | tr -d ' \r'; }
signin() { # email cookiejar
  $C $H -H 'Content-Type: application/json' -d "{\"email\":\"$1\"}" $B/api/auth/request > /dev/null
  sleep 0.5
  $C -c $2 $H -H 'Content-Type: application/json' -d "{\"token\":\"$(lastlink $1)\"}" -o /dev/null -w "%{http_code}" $B/api/auth/verify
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
ok "$(signin bob@example.com $J/b)" 200 "second user signs in"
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

# free tier: 10 a month
for i in $(seq 3 10); do
  r=$($C -b $J/a $H -F report=@$T/cases/case01/report.txt -F sheets=@$T/cases/case01/source.xlsx $B/api/checks | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')
  waitdone $J/a $r > /dev/null
done
ok "$(code -b $J/a $H -F report=@$T/cases/case01/report.txt -F sheets=@$T/cases/case01/source.xlsx $B/api/checks)" 402 "11th check in a month is refused"
ok "$(code -b $J/a $H -X POST $B/api/auth/logout)" 200 "sign out"
ok "$(code -b $J/a $B/api/me)" 401 "signed out for real"
echo "passed $pass, failed $fail"
