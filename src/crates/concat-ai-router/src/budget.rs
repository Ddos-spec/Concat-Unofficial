//! Integer-microdollar circuit breaker for paid requests.
//! Reservations are charged conservatively until a provider reports actual cost.
use std::collections::BTreeMap;

/// One million units equal one USD; integer arithmetic avoids rounding drift.
pub type MicroUsd = u64;

/// A reserved request identifier.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub struct Reservation(u64);

/// Why a paid request could not be authorized or settled.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum BudgetError {
    /// The user did not explicitly approve paid execution.
    ConsentRequired,
    /// Session or daily ceiling would be exceeded.
    Limit,
    /// Invalid cost, arithmetic overflow, or backwards day.
    Invalid,
    /// Reservation was already settled or never existed.
    UnknownReservation,
}

/// In-memory ledger. Persist daily spend in the host before enabling paid jobs.
pub struct SpendBudget {
    session_cap: MicroUsd,
    daily_cap: MicroUsd,
    session: MicroUsd,
    day: u64,
    daily: MicroUsd,
    next: u64,
    pending: BTreeMap<Reservation, (u64, MicroUsd)>,
}

impl SpendBudget {
    /// Initialize with verified existing daily usage and an explicit UTC day.
    pub fn new(session_cap: MicroUsd, daily_cap: MicroUsd, day: u64, daily_used: MicroUsd) -> Self {
        Self {
            session_cap,
            daily_cap,
            session: 0,
            day,
            daily: daily_used,
            next: 0,
            pending: BTreeMap::new(),
        }
    }

    /// Roll over only when there are no unsettled paid requests.
    pub fn advance_day(&mut self, day: u64) -> Result<(), BudgetError> {
        if day < self.day || (day > self.day && !self.pending.is_empty()) {
            return Err(BudgetError::Invalid);
        }
        if day > self.day {
            self.day = day;
            self.daily = 0;
        }
        Ok(())
    }

    /// Reserve a nonzero conservative maximum before submitting any request.
    pub fn reserve(
        &mut self,
        maximum: MicroUsd,
        consent: bool,
    ) -> Result<Reservation, BudgetError> {
        if !consent {
            return Err(BudgetError::ConsentRequired);
        }
        if maximum == 0 {
            return Err(BudgetError::Invalid);
        }
        let session = self
            .session
            .checked_add(maximum)
            .ok_or(BudgetError::Invalid)?;
        let daily = self
            .daily
            .checked_add(maximum)
            .ok_or(BudgetError::Invalid)?;
        if session > self.session_cap || daily > self.daily_cap {
            return Err(BudgetError::Limit);
        }
        let id = Reservation(self.next);
        self.next = self.next.checked_add(1).ok_or(BudgetError::Invalid)?;
        self.session = session;
        self.daily = daily;
        self.pending.insert(id, (self.day, maximum));
        Ok(id)
    }

    /// Settle with verified actual cost, or retain the full reservation when unknown.
    /// An unexpectedly high actual charge is recorded, never hidden; further calls
    /// are then blocked by the configured caps.
    pub fn settle(&mut self, id: Reservation, actual: Option<MicroUsd>) -> Result<(), BudgetError> {
        let &(day, maximum) = self
            .pending
            .get(&id)
            .ok_or(BudgetError::UnknownReservation)?;
        if day != self.day {
            return Err(BudgetError::Invalid);
        }
        let actual = actual.unwrap_or(maximum);
        let session = self
            .session
            .checked_sub(maximum)
            .and_then(|v| v.checked_add(actual))
            .ok_or(BudgetError::Invalid)?;
        let daily = self
            .daily
            .checked_sub(maximum)
            .and_then(|v| v.checked_add(actual))
            .ok_or(BudgetError::Invalid)?;
        self.session = session;
        self.daily = daily;
        self.pending.remove(&id);
        Ok(())
    }

    /// Return session and current UTC-day committed plus reserved amounts.
    pub fn used(&self) -> (MicroUsd, MicroUsd) {
        (self.session, self.daily)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn consent_reservation_and_actual_cost() {
        let mut b = SpendBudget::new(100, 80, 1, 20);
        assert_eq!(b.reserve(10, false), Err(BudgetError::ConsentRequired));
        let a = b.reserve(60, true).unwrap();
        assert_eq!(b.reserve(1, true), Err(BudgetError::Limit));
        assert_eq!(b.advance_day(2), Err(BudgetError::Invalid));
        b.settle(a, Some(20)).unwrap();
        assert_eq!(b.used(), (20, 40));
        assert_eq!(b.settle(a, Some(0)), Err(BudgetError::UnknownReservation));
        let c = b.reserve(40, true).unwrap();
        b.settle(c, Some(90)).unwrap();
        assert_eq!(b.used(), (110, 130));
        assert_eq!(b.reserve(1, true), Err(BudgetError::Limit));
        b.advance_day(2).unwrap();
        assert_eq!(b.used(), (110, 0));
        assert_eq!(b.reserve(1, true), Err(BudgetError::Limit));
    }
}
