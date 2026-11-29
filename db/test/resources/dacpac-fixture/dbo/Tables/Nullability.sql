-- Explicit NULL, explicit NOT NULL, and unspecified (nullable under default ANSI settings).
CREATE TABLE [dbo].[Nullability] (
    [NotNullCol]     INT           NOT NULL,
    [NullCol]        INT           NULL,
    [DefaultCol]     INT,
    [NullStringCol]  NVARCHAR (20) NULL,
    [NullDateCol]    DATE          NULL
);
