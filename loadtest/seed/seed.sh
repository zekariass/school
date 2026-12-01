#!/usr/bin/env bash
# Seeds a load-test tenant into a LOCAL or STAGING database (never production) and writes the fixture file the k6 scripts read.
#
#   LOADTEST_ALLOW_HOST=localhost \
#   PGHOST=localhost PGPORT=5442 PGUSER=school PGPASSWORD=school PGDATABASE=school_loadtest \
#   loadtest/seed/seed.sh --profile small --out /tmp/loadtest-fixture.json
#
# Profiles (schools x classes x students per class; guardians 3 per 2 students, teachers 1 lead per class + 1 subject teacher per 4):
#   small  2 x 6 x 25        = 300 students      smoke runs, CI-sized checks
#   pilot  10 x 40 x 35      = 14,000 students   the assumed pilot (docs/ops/Load_Testing.md)
#   x10    100 x 40 x 35     = 140,000 students  10x headroom
# Override any dimension with --schools/--classes/--students.
#
# Safety, in the order it is checked: LOADTEST_ALLOW_HOST must equal the database host exactly; host and database names that
# look like production are refused; a host that is not loopback also needs LOADTEST_CONFIRM_NOT_PRODUCTION=yes; a database that
# already holds schools of its own (not created by this script) is refused unless LOADTEST_ALLOW_EXISTING_SCHOOLS=yes. The
# fixture (which contains the throw-away password) is written only to --out, which must be outside the repository.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo="$(cd "$here/../.." && pwd)"

profile="small"; schools=""; classes=""; students=""; out=""; country="${LOADTEST_COUNTRY:-}"
export_classes=40; export_guardians=10
while [[ $# -gt 0 ]]; do
  case "$1" in
    --profile) profile="$2"; shift 2 ;;
    --schools) schools="$2"; shift 2 ;;
    --classes) classes="$2"; shift 2 ;;
    --students) students="$2"; shift 2 ;;
    --out) out="$2"; shift 2 ;;
    --country) country="$2"; shift 2 ;;
    --export-classes) export_classes="$2"; shift 2 ;;
    --export-guardians) export_guardians="$2"; shift 2 ;;
    -h|--help) sed -n '2,19p' "${BASH_SOURCE[0]}"; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done

case "$profile" in
  small) d_schools=2;   d_classes=6;  d_students=25 ;;
  pilot) d_schools=10;  d_classes=40; d_students=35 ;;
  x10)   d_schools=100; d_classes=40; d_students=35 ;;
  *) echo "unknown profile: $profile (small, pilot, x10)" >&2; exit 2 ;;
esac
schools="${schools:-$d_schools}"; classes="${classes:-$d_classes}"; students="${students:-$d_students}"
for v in "$schools" "$classes" "$students" "$export_classes" "$export_guardians"; do
  [[ "$v" =~ ^[0-9]+$ ]] && [[ "$v" -ge 1 ]] || { echo "dimensions must be positive integers" >&2; exit 2; }
done

# --- guards -------------------------------------------------------------------------------------------------------------
host="${PGHOST:-localhost}"; db="${PGDATABASE:-}"
[[ -n "$db" ]] || { echo "refusing: set PGDATABASE (no default database is ever assumed)" >&2; exit 3; }
[[ -n "${LOADTEST_ALLOW_HOST:-}" && "${LOADTEST_ALLOW_HOST}" == "$host" ]] \
  || { echo "refusing: LOADTEST_ALLOW_HOST must be set to the database host exactly ('$host')" >&2; exit 3; }
shopt -s nocasematch
if [[ "$host" =~ (prod|production|live|prd) || "$db" =~ (prod|production|live|prd) ]]; then
  echo "refusing: '$host' / '$db' looks like production" >&2; exit 3
fi
shopt -u nocasematch
if [[ ! "$host" =~ ^(localhost|127\.0\.0\.1|::1)$ ]] && [[ "${LOADTEST_CONFIRM_NOT_PRODUCTION:-}" != "yes" ]]; then
  echo "refusing: '$host' is not loopback; set LOADTEST_CONFIRM_NOT_PRODUCTION=yes if it is a staging or disposable database" >&2; exit 3
fi
[[ -n "$out" ]] || { echo "refusing: give --out <file> (the fixture holds the throw-away password; it must not live in the repository)" >&2; exit 3; }
out_abs="$(cd "$(dirname "$out")" && pwd)/$(basename "$out")"
case "$out_abs" in
  "$repo"/*) echo "refusing: --out is inside the repository ($repo); use a temp directory" >&2; exit 3 ;;
esac
command -v psql >/dev/null || { echo "psql is required" >&2; exit 4; }
psql_run() { psql -X -v ON_ERROR_STOP=1 "$@"; }

foreign="$(psql_run -Atc "select count(*) from schools where slug not like 'lt-%'" || true)"
if [[ "${foreign:-x}" != "0" && "${LOADTEST_ALLOW_EXISTING_SCHOOLS:-}" != "yes" ]]; then
  echo "refusing: '$db' already holds ${foreign:-an unknown number of} schools that are not load-test schools; seed a fresh database, or set LOADTEST_ALLOW_EXISTING_SCHOOLS=yes" >&2
  exit 3
fi
if [[ -z "$country" ]]; then
  # the platform's own default country (D42: no country is named in code); a different one can be given with --country
  country="$(psql_run -Atc "select value #>> '{}' from settings where key = 'platform.default_country' and scope_type = 'PLATFORM'" || true)"
  [[ -n "$country" ]] || country="$(psql_run -Atc "select code from countries where status = 'ENABLED' order by code limit 1")"
fi
[[ "$country" =~ ^[A-Z]{2}$ ]] || { echo "could not determine an ENABLED country; pass --country XX" >&2; exit 3; }

# --- the throw-away password and its argon2id hash, computed once ---------------------------------------------------------
tag="$(openssl rand -hex 3)"
pw="Lt-$(openssl rand -hex 12)"
m2="${M2_REPO:-$HOME/.m2/repository}"
jar() { find "$m2/$1" -name "$2" -not -name '*sources*' 2>/dev/null | sort | tail -1; }
crypto="$(jar org/springframework/security/spring-security-crypto 'spring-security-crypto-*.jar')"
bc="$(jar org/bouncycastle/bcprov-jdk18on 'bcprov-jdk18on-*.jar')"
jcl="$(jar org/springframework/spring-jcl 'spring-jcl-*.jar')"
[[ -n "$crypto" && -n "$bc" && -n "$jcl" ]] || { echo "need spring-security-crypto, bcprov and spring-jcl in $m2 (build the backend once: apps/backend/mvnw package)" >&2; exit 4; }
javabin="${JAVA25_HOME:+$JAVA25_HOME/bin/}java"; [[ -x "/opt/homebrew/opt/openjdk@25/bin/java" && -z "${JAVA25_HOME:-}" ]] && javabin="/opt/homebrew/opt/openjdk@25/bin/java"
pwhash="$("$javabin" -cp "$crypto:$bc:$jcl" "$here/HashPassword.java" "$pw")"
[[ "$pwhash" == \$argon2* ]] || { echo "could not hash the password" >&2; exit 4; }

echo "seeding $schools schools x $classes classes x $students students into $db@$host (country $country, tag $tag) ..."
start=$(date +%s)
psql_run -q \
  -v schools="$schools" -v classes="$classes" -v students="$students" -v tag="$tag" -v country="$country" \
  -v pwhash="$pwhash" -v pw="$pw" -v export_classes="$export_classes" -v export_guardians="$export_guardians" \
  -v fixture_out="$out_abs" -f "$here/seed.sql"
chmod 600 "$out_abs"
echo "done in $(( $(date +%s) - start )) s; fixture (contains the throw-away password; do not commit): $out_abs"
