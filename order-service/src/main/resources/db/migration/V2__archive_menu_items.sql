-- Deleting a menu item hides it: order lines keep referring to it.
-- A nullable column without a default changes only the catalogue, no row is rewritten.
ALTER TABLE menu_item ADD COLUMN archived_at timestamptz;

ALTER TABLE menu_item ADD CONSTRAINT menu_item_archived_is_unavailable
    CHECK (archived_at IS NULL OR NOT available);
