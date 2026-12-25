//! `NonEmptyVec<T>`: Scala `zio.NonEmptyChunk` (a non-empty JSON array).

use std::ops::Deref;

use serde::{Deserialize, Deserializer, Serialize, Serializer};

/// A vector with at least one element. JSON: a non-empty array (`[]` is a decode error
/// `"expected a non-empty array"`).
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct NonEmptyVec<T>(Vec<T>);

impl<T> NonEmptyVec<T> {
    /// A single element.
    pub fn of(head: T) -> NonEmptyVec<T> {
        NonEmptyVec(vec![head])
    }

    /// `head` followed by `tail`.
    pub fn with_tail(head: T, tail: impl IntoIterator<Item = T>) -> NonEmptyVec<T> {
        let mut v = vec![head];
        v.extend(tail);
        NonEmptyVec(v)
    }

    /// `None` when `vec` is empty.
    pub fn from_vec(vec: Vec<T>) -> Option<NonEmptyVec<T>> {
        if vec.is_empty() {
            None
        } else {
            Some(NonEmptyVec(vec))
        }
    }

    pub fn first(&self) -> &T {
        &self.0[0]
    }

    pub fn last(&self) -> &T {
        &self.0[self.0.len() - 1]
    }

    pub fn as_slice(&self) -> &[T] {
        &self.0
    }

    pub fn into_vec(self) -> Vec<T> {
        self.0
    }

    pub fn push(&mut self, item: T) {
        self.0.push(item);
    }

    pub fn map<U>(self, f: impl FnMut(T) -> U) -> NonEmptyVec<U> {
        NonEmptyVec(self.0.into_iter().map(f).collect())
    }
}

impl<T> Deref for NonEmptyVec<T> {
    type Target = [T];
    fn deref(&self) -> &[T] {
        &self.0
    }
}

impl<T> AsRef<[T]> for NonEmptyVec<T> {
    fn as_ref(&self) -> &[T] {
        &self.0
    }
}

impl<T> From<NonEmptyVec<T>> for Vec<T> {
    fn from(v: NonEmptyVec<T>) -> Vec<T> {
        v.0
    }
}

impl<T> TryFrom<Vec<T>> for NonEmptyVec<T> {
    type Error = &'static str;
    fn try_from(v: Vec<T>) -> Result<Self, Self::Error> {
        NonEmptyVec::from_vec(v).ok_or("expected a non-empty array")
    }
}

impl<T> IntoIterator for NonEmptyVec<T> {
    type Item = T;
    type IntoIter = std::vec::IntoIter<T>;
    fn into_iter(self) -> Self::IntoIter {
        self.0.into_iter()
    }
}

impl<'a, T> IntoIterator for &'a NonEmptyVec<T> {
    type Item = &'a T;
    type IntoIter = std::slice::Iter<'a, T>;
    fn into_iter(self) -> Self::IntoIter {
        self.0.iter()
    }
}

impl<T: Serialize> Serialize for NonEmptyVec<T> {
    fn serialize<S: Serializer>(&self, s: S) -> Result<S::Ok, S::Error> {
        self.0.serialize(s)
    }
}

impl<'de, T: Deserialize<'de>> Deserialize<'de> for NonEmptyVec<T> {
    fn deserialize<D: Deserializer<'de>>(d: D) -> Result<Self, D::Error> {
        let v = Vec::<T>::deserialize(d)?;
        NonEmptyVec::from_vec(v)
            .ok_or_else(|| serde::de::Error::custom("expected a non-empty array"))
    }
}

/// `nonempty![a, b, c]` — a [`NonEmptyVec`] literal.
#[macro_export]
macro_rules! nonempty {
    ($head:expr $(, $tail:expr)* $(,)?) => {
        $crate::NonEmptyVec::with_tail($head, [$($tail),*])
    };
}
