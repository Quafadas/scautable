-- Computed columns are not supported by the reader: it should fail with a clear error.
CREATE TABLE [dbo].[ComputedColumn] (
    [Qty]   INT             NOT NULL,
    [Price] DECIMAL (18, 4) NOT NULL,
    [Total] AS ([Qty] * [Price])
);
