#!/bin/sh
# Both artifacts identify the actual checkout, including squash commits on main.
set -eu
commit=$(git rev-parse --verify HEAD)
printf 'test-%.7s\n' "$commit"
