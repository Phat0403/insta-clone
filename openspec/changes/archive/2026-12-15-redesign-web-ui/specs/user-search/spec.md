## MODIFIED Requirements

### Requirement: Web search box
The web app SHALL provide a search box (see "Web search panel" for where it is shown) that queries as the user types once the input has at least 2 characters (after normalization), waiting for a short pause in typing, and shows results with username and display name. It SHALL show a "No users found" message for an empty result. Results SHALL be selectable by mouse or by arrow keys and Enter, and selecting one SHALL open that user's profile; Escape SHALL close the results.

#### Scenario: Type-ahead to profile
- **WHEN** a user types `ana` in the search box and clicks `ana_dev` in the results
- **THEN** the profile page `/ana_dev` is shown

#### Scenario: Keyboard selection
- **WHEN** a user types `ana`, presses the down arrow and Enter
- **THEN** the profile of the first result is shown

#### Scenario: Too short input does not query
- **WHEN** a user types a single character
- **THEN** no search request is sent and no results are shown

## ADDED Requirements

### Requirement: Web search panel
From 768 px wide the search box SHALL be in a panel that slides out from the navigation when the user chooses "Search", with focus moved into the box. The panel SHALL close on Escape, on choosing "Search" again, on a click outside it and after a result is selected. Below 768 px wide the search box SHALL be in the top bar.

#### Scenario: Search panel opens from the navigation
- **WHEN** a user on a 1280 px wide window chooses "Search" in the sidebar
- **THEN** the search panel slides out with the search box focused, and choosing "Search" again closes it

#### Scenario: Phone top bar search
- **WHEN** a user opens the home page in a 390 px wide window
- **THEN** the search box is shown in the top bar
