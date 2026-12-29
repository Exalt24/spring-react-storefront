-- A product can carry one HLS video and a minimum buyer age.
-- video_key names a folder under the media root; null means no video.
alter table product add column min_age integer check (min_age between 13 and 99);
alter table product add column video_key varchar(80);

update product set video_key = 'aud-1001' where sku = 'AUD-1001';

insert into category (slug, name) values ('cellar', 'Cellar');

insert into product (sku, name, description, price_cents, stock_qty, image_url, category_id, min_age, video_key)
select 'CEL-4001', 'Single Malt Tasting Set',
       'Four small bottles with tasting notes. Buyers must be 18 or over.',
       5400, 10, '/img/cel-4001.jpg', id, 18, 'cel-4001' from category where slug = 'cellar';
