# MindPage 0.1.72

## Figure placement and crop refinement
- Figure markers are anchored to the paragraph that explicitly references the same figure number, instead of being left at the end of a multi-page handout chunk.
- Automatic figure insertion now requires an in-text reference; figures without a reliable anchor are not dumped at the end of the handout.
- Reduced crop padding on the top and sides while retaining a small safety margin around diagram content.
- Reduced extra crop expansion around caption-derived regions to limit blank margins.
