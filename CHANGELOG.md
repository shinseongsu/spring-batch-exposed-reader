# Changelog

## [Unreleased]

### Added
- `ExposedPagingItemReader`, `ExposedCursorItemReader`
- `ZeroOffsetPagingItemReader`, `ZeroOffsetCursorItemReader` (ASC/DESC, restart from the saved key)
- Row mapping by constructor parameter names: `ExposedCursorItemReader<Order>(...) { query }` without `rowMapper`
