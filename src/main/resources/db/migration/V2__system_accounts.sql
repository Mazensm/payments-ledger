-- The "external" side of deposits and withdrawals. These may go negative: a balance of -500
-- on EXTERNAL USD means 500 USD has entered the ledger from outside.
insert into accounts (id, owner_name, currency, type, allow_negative)
select gen_random_uuid(), 'External ' || c, c, 'SYSTEM', true
from unnest(array['USD', 'EUR', 'GBP', 'CAD', 'SDG', 'EGP']) as c;
