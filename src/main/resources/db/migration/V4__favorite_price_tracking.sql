ALTER TABLE favorite_cars ADD COLUMN tracked_price INTEGER;
UPDATE favorite_cars SET tracked_price = (
    SELECT price_value FROM cars WHERE id = favorite_cars.car_id AND price_value > 0
);
