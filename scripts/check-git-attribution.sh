#!/bin/sh
set -eu

EXPECTED_NAME='Affan-cybersecuritist'
EXPECTED_EMAIL='216825110+Affan-cybersecuritist@users.noreply.github.com'
BASE="${1:-}"
HEAD="${2:-HEAD}"

if [ -z "$BASE" ] || printf '%s' "$BASE" | grep -Eq '^0+$'; then
    COMMITS="$(git rev-list "$HEAD" --max-count=1)"
else
    COMMITS="$(git rev-list "$HEAD" "^$BASE")"
fi

if [ -z "$COMMITS" ]; then
    printf 'Attribution check passed: no new commits to inspect.\n'
    exit 0
fi

for commit in $COMMITS; do
    ident="$(git show -s --format='%an%x1f%ae%x1f%cn%x1f%ce' "$commit")"
    separator="$(printf '\037')"
    old_ifs="$IFS"
    IFS="$separator"
    set -- $ident
    IFS="$old_ifs"
    author_name="$1"
    author_email="$2"
    committer_name="$3"
    committer_email="$4"
    if [ "$author_name" != "$EXPECTED_NAME" ] || [ "$author_email" != "$EXPECTED_EMAIL" ] ||
       [ "$committer_name" != "$EXPECTED_NAME" ] || [ "$committer_email" != "$EXPECTED_EMAIL" ]; then
        printf 'Blocked commit %s: author and committer must both be %s <%s>.\n' "$commit" "$EXPECTED_NAME" "$EXPECTED_EMAIL" >&2
        exit 1
    fi
    if git show -s --format=%B "$commit" | grep -Eiq '^Co-authored-by:'; then
        printf 'Blocked commit %s: remove the Co-authored-by trailer.\n' "$commit" >&2
        exit 1
    fi
done

printf 'Attribution check passed for %s new commit(s).\n' "$(printf '%s\n' "$COMMITS" | wc -l | tr -d ' ')"
