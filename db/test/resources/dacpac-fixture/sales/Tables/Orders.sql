-- A table outside dbo.
CREATE TABLE [sales].[Orders] (
    [OrderId]  INT             NOT NULL,
    [Customer] NVARCHAR (100)  NOT NULL,
    [Amount]   DECIMAL (18, 2) NULL,
    [PlacedAt] DATETIME2 (3)   NOT NULL
);
