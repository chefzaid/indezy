import {
  hasVehicle,
  kilometreScale,
  mileageAmount,
  needsReceipt,
  scaleFirstBand,
  scaleHorsepower,
  vatOf
} from './expense.models';

describe('expense.models', () => {
  it('computes included VAT and receipt requirements', () => {
    expect(vatOf(120, 20)).toBe(20);
    expect(vatOf(110, 10)).toBe(10);
    expect(vatOf(100, 0)).toBe(0);
    expect(needsReceipt('MEALS')).toBeTrue();
    expect(needsReceipt(null)).toBeTrue();
    expect(needsReceipt('MILEAGE')).toBeFalse();
  });

  it('normalizes scale horsepower, first band, and vehicle presence across vehicle types', () => {
    expect(scaleHorsepower('MOPED', 5)).toBeNull();
    expect(scaleHorsepower('MOTORCYCLE', null)).toBe(2);
    expect(scaleHorsepower('MOTORCYCLE', 2)).toBe(2);
    expect(scaleHorsepower('MOTORCYCLE', 4)).toBe(5);
    expect(scaleHorsepower('MOTORCYCLE', 8)).toBe(6);
    expect(scaleHorsepower(undefined, null)).toBe(3);
    expect(scaleHorsepower('CAR', 1)).toBe(3);
    expect(scaleHorsepower('CAR', 5)).toBe(5);
    expect(scaleHorsepower('CAR', 12)).toBe(7);

    expect(scaleFirstBand(undefined)).toBe(5000);
    expect(scaleFirstBand('CAR')).toBe(5000);
    expect(scaleFirstBand('MOTORCYCLE')).toBe(3000);
    expect(scaleFirstBand('MOPED')).toBe(3000);

    expect(hasVehicle('MOPED', null)).toBeTrue();
    expect(hasVehicle('CAR', 5)).toBeTrue();
    expect(hasVehicle('CAR', null)).toBeFalse();
    expect(hasVehicle(undefined, undefined)).toBeFalse();
  });

  it('computes kilometreScale and incremental mileageAmount across all bands and electric bonus', () => {
    // Car 5 CV: <=5000, <=20000, >20000
    expect(kilometreScale({ type: 'CAR', horsepower: 5, electric: false }, 1000)).toBe(636);
    expect(kilometreScale({ type: 'CAR', horsepower: 5, electric: false }, 10000)).toBe(4965);
    expect(kilometreScale({ type: 'CAR', horsepower: 5, electric: false }, 25000)).toBe(10675);
    expect(kilometreScale({ type: 'CAR', horsepower: 5, electric: true }, 1000)).toBe(763.2);

    // Motorcycle 5 CV: <=3000, <=6000, >6000
    expect(kilometreScale({ type: 'MOTORCYCLE', horsepower: 4, electric: false }, 2000)).toBe(936);
    expect(kilometreScale({ type: 'MOTORCYCLE', horsepower: 4, electric: false }, 4000)).toBe(1486);
    expect(kilometreScale({ type: 'MOTORCYCLE', horsepower: 4, electric: false }, 8000)).toBe(2200);

    // Moped: <=3000, <=6000, >6000 + electric bonus
    expect(kilometreScale({ type: 'MOPED', horsepower: null, electric: false }, 2000)).toBe(630);
    expect(kilometreScale({ type: 'MOPED', horsepower: null, electric: false }, 5000)).toBe(1106);
    expect(kilometreScale({ type: 'MOPED', horsepower: null, electric: true }, 7000)).toBe(1663.2);

    // Incremental band crossing
    const car = { horsepower: 4, electric: false };
    expect(mileageAmount(car, 4500, 1000)).toBe(Math.round((kilometreScale(car, 5500) - kilometreScale(car, 4500)) * 100) / 100);
  });
});
