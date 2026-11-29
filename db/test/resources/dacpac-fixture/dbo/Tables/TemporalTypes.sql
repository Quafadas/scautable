CREATE TABLE [dbo].[TemporalTypes] (
    [DateCol]           DATE               NOT NULL,
    [TimeCol]           TIME (7)           NOT NULL,
    [DateTimeCol]       DATETIME           NOT NULL,
    [DateTime2Col]      DATETIME2 (7)      NOT NULL,
    [SmallDateTimeCol]  SMALLDATETIME      NOT NULL,
    [DateTimeOffsetCol] DATETIMEOFFSET (7) NOT NULL
);
