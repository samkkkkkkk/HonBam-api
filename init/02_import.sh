#!/bin/bash
set -euo pipefail

echo "[mysql init] CSV import start"

DB="${MYSQL_DATABASE:-honbam}"
CSV="${RECIPE_CSV:-/var/lib/mysql-files/cocktail_recipe.csv}"

if [ ! -f "$CSV" ]; then
  echo "[mysql init] CSV not found at $CSV — skip"
  exit 0
fi

# 줄바꿈은 CSV 파일(LF)에 맞춘다
mysql --local-infile=1 -u root -p"$MYSQL_ROOT_PASSWORD" "$DB" -e "
LOAD DATA LOCAL INFILE '${CSV}'
INTO TABLE tbl_recipe
CHARACTER SET utf8mb4
FIELDS TERMINATED BY ',' OPTIONALLY ENCLOSED BY '\"' ESCAPED BY ''
LINES TERMINATED BY '\n'
IGNORE 1 ROWS
(@csv_id, cocktail_img, cocktail_name, @recipe_raw, @detail_raw)
SET data_id = NULL,
    recipe = NULLIF(@recipe_raw,''),
    recipe_detail = NULLIF(@detail_raw,'');
"

echo "[mysql init] CSV import done"
