# First-fit decreasing cutting

The input is a batch of order rows for one compatible material profile. The planner expands quantities, sorts pieces by descending length, and places each piece in the first open bar with enough capacity for the piece and one cut’s kerf. It opens a bar when no current bar fits. Order references break equal-length ties deterministically.

For `n` pieces and `b` bars, sorting costs O(n log n), first-fit placement costs O(n × b) and storage is O(n + b). The prototype caps batches at 2,000 pieces across 200 demand rows. Final validation reconciles the demand by reference and length and checks the accounting for every bar.

Utilisation is finished piece length divided by total stock length. Kerf is consumed length and excluded from finished-piece utilisation. For three 3,400 mm pieces and three 2,500 mm pieces from 6,000 mm bars with 3 mm kerf, the planner uses three bars, consumes 18 mm of kerf and leaves 282 mm across all bars. This result is exact for the sample. First-fit decreasing is a heuristic for general input.
